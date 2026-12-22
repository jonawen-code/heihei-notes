# Version: v2.6.4 - HeyNote RAG Service (Split Count vs List + Default Top-K 10)
"""
HeyNote Local RAG (Retrieval-Augmented Generation) Service.

Design constraints:
- Zero third-party dependencies (Python 3.9+ standard library only).
- Reuses note scanning, frontmatter/title parsing, and encryption detection
  directly from ``backend.main``.
- Privacy-first: encrypted notes (private: true / ENC_V1: / ENC_V2:) NEVER have
  their body read into chunks, embedded, or stored in SQLite. Only their
  plaintext title (and folder name if present) is embedded for reminder hints.
"""

from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import re
import sqlite3
import struct
import threading
import time
from typing import Any, Dict, List, Optional, Set, Tuple
import urllib.error
import urllib.request

# ---------------------------------------------------------------------------
# Configuration (overridable via environment variables)
# ---------------------------------------------------------------------------

RAG_SERVICE_VERSION = "V1.0 - HeyNote Local RAG Service"

OLLAMA_BASE_URL = os.environ.get("OLLAMA_BASE_URL", "http://192.168.31.133:11434").rstrip("/")
RAG_EMBED_MODEL = os.environ.get("RAG_EMBED_MODEL", "bge-m3:latest")
RAG_CHAT_MODEL = os.environ.get("RAG_CHAT_MODEL", "qwen2.5:7b")

OLLAMA_TIMEOUT = float(os.environ.get("OLLAMA_TIMEOUT", "3"))
OLLAMA_PROBE_TIMEOUT = float(os.environ.get("OLLAMA_PROBE_TIMEOUT", "0.8"))
OLLAMA_COOLDOWN_SECONDS = float(os.environ.get("OLLAMA_COOLDOWN_SECONDS", "60"))
OLLAMA_EMBED_TIMEOUT = float(os.environ.get("OLLAMA_EMBED_TIMEOUT", "30"))
OLLAMA_CHAT_TIMEOUT = float(os.environ.get("OLLAMA_CHAT_TIMEOUT", "60"))

_ollama_offline_until = 0.0
_probe_lock = threading.Lock()


def _mark_local_ollama_offline() -> None:
    """Trip the local Ollama circuit breaker for OLLAMA_COOLDOWN_SECONDS."""
    global _ollama_offline_until
    with _probe_lock:
        _ollama_offline_until = time.monotonic() + OLLAMA_COOLDOWN_SECONDS


def _clear_local_ollama_offline() -> None:
    """Clear the local Ollama cooldown after a successful probe."""
    global _ollama_offline_until
    with _probe_lock:
        _ollama_offline_until = 0.0


def _is_local_ollama_available() -> bool:
    """
    Fast health probe for local Ollama with short timeout (default 0.8s) and
    cooldown circuit breaker (default 60s).
    """
    with _probe_lock:
        if time.monotonic() < _ollama_offline_until:
            return False
    try:
        _ollama_request("/api/tags", payload=None, timeout=OLLAMA_PROBE_TIMEOUT)
    except OllamaOfflineError:
        _mark_local_ollama_offline()
        return False
    _clear_local_ollama_offline()
    return True

# SiliconFlow (OpenAI-compatible) cloud configuration
# Default Embedding provider is "siliconflow" (BAAI/bge-m3).
# Set RAG_EMBED_PROVIDER=ollama explicitly to use local Ollama embeddings.
RAG_EMBED_PROVIDER = (os.environ.get("RAG_EMBED_PROVIDER", "siliconflow").strip().lower() or "siliconflow")
SILICONFLOW_API_BASE = os.environ.get("SILICONFLOW_API_BASE", "https://api.siliconflow.cn/v1").rstrip("/")
SILICONFLOW_API_KEY = os.environ.get("SILICONFLOW_API_KEY", "").strip()
SILICONFLOW_CHAT_MODEL = os.environ.get("SILICONFLOW_CHAT_MODEL", "Qwen/Qwen2.5-7B-Instruct")
SILICONFLOW_EMBED_MODEL = os.environ.get("SILICONFLOW_EMBED_MODEL", "BAAI/bge-m3")


def _use_ollama_embedding() -> bool:
    """Return True only when local Ollama embeddings are explicitly enabled via RAG_EMBED_PROVIDER=ollama."""
    return RAG_EMBED_PROVIDER == "ollama"

# v2.6.3: Generic OpenAI-compatible cloud LLM configuration (e.g. DeepSeek deepseek-flash)
# Takes precedence over SILICONFLOW_* for chat completions when set. Keys are NEVER logged or echoed.
def _normalize_openai_base(raw_url: str) -> str:
    url = (raw_url or "").strip().rstrip("/")
    if not url:
        return ""
    if "api.deepseek.com" in url and not re.search(r"/v\d+$", url):
        url = f"{url}/v1"
    return url

RAG_LLM_BASE_URL = _normalize_openai_base(os.environ.get("RAG_LLM_BASE_URL", "")) or SILICONFLOW_API_BASE
RAG_LLM_API_KEY = os.environ.get("RAG_LLM_API_KEY", "").strip() or SILICONFLOW_API_KEY
RAG_LLM_MODEL = os.environ.get("RAG_LLM_MODEL", "").strip() or SILICONFLOW_CHAT_MODEL

_DEFAULT_NOTES_DATA_DIR = Path(os.environ.get("NOTES_DATA_DIR", "/data")).resolve()
RAG_DB_PATH = Path(os.environ.get("RAG_DB_PATH") or str(_DEFAULT_NOTES_DATA_DIR / "rag_index.db"))


def is_cloud_configured() -> bool:
    """Return True if a non-empty cloud LLM or SiliconFlow API key is configured (never exposes the key)."""
    return bool(RAG_LLM_API_KEY or SILICONFLOW_API_KEY)

CHUNK_TARGET_SIZE = 450
CHUNK_MAX_SIZE = 500
CHUNK_MIN_SIZE = 400
CHUNK_OVERLAP = 50

RAG_PLAIN_MIN_SCORE = float(os.environ.get("RAG_PLAIN_MIN_SCORE", "0.42"))
RAG_PLAIN_REL_MARGIN = float(os.environ.get("RAG_PLAIN_REL_MARGIN", "0.12"))
RAG_FTS_MIN_SCORE = float(os.environ.get("RAG_FTS_MIN_SCORE", "0.34"))
RAG_WEAK_TOP_SCORE_THRESHOLD = float(os.environ.get("RAG_WEAK_TOP_SCORE_THRESHOLD", "0.48"))
RAG_WEAK_MAX_RESULTS = int(os.environ.get("RAG_WEAK_MAX_RESULTS", "3"))
RAG_ENCRYPTED_MIN_SCORE = float(os.environ.get("RAG_ENCRYPTED_MIN_SCORE", "0.55"))
RAG_ENCRYPTED_REL_MARGIN = float(os.environ.get("RAG_ENCRYPTED_REL_MARGIN", "0.15"))
RAG_RRF_K = int(os.environ.get("RAG_RRF_K", "60"))

HEADING_RE = re.compile(r"^\s*#{1,6}\s+")
SEMANTIC_HEADING_RE = re.compile(r"^\s*(#{1,3})\s+(.+?)\s*$")
_FTS_ALNUM_RE = re.compile(r"[a-z0-9][a-z0-9._\-+]*")
_FTS_CJK_RE = re.compile(r"[\u4e00-\u9fff]+")


# ---------------------------------------------------------------------------
# Exceptions
# ---------------------------------------------------------------------------

class OllamaOfflineError(RuntimeError):
    """Raised when the local Ollama service is unreachable, times out, or returns an error."""


# ---------------------------------------------------------------------------
# Helpers: Time, Hashing, Vectors
# ---------------------------------------------------------------------------

def _clean_folder(folder: Optional[str]) -> Optional[str]:
    """Normalize folder value so empty strings or literal 'null'/'none'/'~' become None."""
    if folder is None:
        return None
    s = str(folder).strip()
    if not s or s.lower() in ("null", "none", "~"):
        return None
    return s


def _utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _compute_file_sha256(file_path: Path) -> str:
    h = hashlib.sha256()
    with open(file_path, "rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def pack_embedding(vector: List[float]) -> bytes:
    """Pack a float list into little-endian float32 bytes for SQLite BLOB storage."""
    if not vector:
        return b""
    return struct.pack(f"<{len(vector)}f", *vector)


def unpack_embedding(blob: bytes) -> List[float]:
    """Unpack little-endian float32 bytes from SQLite BLOB back into a float list."""
    if not blob:
        return []
    count = len(blob) // 4
    if count <= 0 or len(blob) != count * 4:
        return []
    return list(struct.unpack(f"<{count}f", blob))


def cosine_similarity(vec_a: List[float], vec_b: List[float]) -> float:
    """Compute cosine similarity between two equal-length vectors using stdlib math."""
    if not vec_a or not vec_b or len(vec_a) != len(vec_b):
        return 0.0
    dot = 0.0
    norm_a = 0.0
    norm_b = 0.0
    for a, b in zip(vec_a, vec_b):
        dot += a * b
        norm_a += a * a
        norm_b += b * b
    if norm_a <= 0.0 or norm_b <= 0.0:
        return 0.0
    return dot / (math.sqrt(norm_a) * math.sqrt(norm_b))


def _vector_norm(vec: List[float]) -> float:
    if not vec:
        return 0.0
    return math.sqrt(sum(x * x for x in vec))


def _cosine_with_norms(vec_a: List[float], norm_a: float, vec_b: List[float], norm_b: float) -> float:
    if norm_a <= 0.0 or norm_b <= 0.0 or len(vec_a) != len(vec_b):
        return 0.0
    dot = 0.0
    for a, b in zip(vec_a, vec_b):
        dot += a * b
    return dot / (norm_a * norm_b)


def _tokenize_for_fts(text: str) -> str:
    """
    Zero-dependency tokenizer for SQLite FTS5 unicode61:
    - Keeps ASCII words/models/numbers intact (e.g. nas, bge-m3, iphone15).
    - Emits CJK bigrams + individual characters so Chinese recipe/proper-noun
      queries match accurately without jieba or external extensions.
    """
    cleaned = (text or "").lower()
    if not cleaned.strip():
        return ""
    tokens: List[str] = []
    tokens.extend(_FTS_ALNUM_RE.findall(cleaned))
    for seg in _FTS_CJK_RE.findall(cleaned):
        n = len(seg)
        if n == 1:
            tokens.append(seg)
        else:
            for i in range(n - 1):
                tokens.append(seg[i : i + 2])
            if n <= 16:
                for ch in seg:
                    tokens.append(ch)
    return " ".join(tokens)


# Lightweight Chinese stop/colloquial phrases (longest first) stripped before FTS5 bigram generation
_FTS_STOP_PHRASES: Tuple[str, ...] = (
    "我想问一下", "请问一下", "帮我查一下", "帮我找一下", "能不能", "可以吗", "有没有",
    "怎么样", "是什么", "为什么", "告诉我", "挺喜欢", "最喜欢", "比较喜欢",
    "我是", "我在", "我有", "我的", "我们", "你是", "你的", "他是", "他的",
    "还是", "或者", "非常", "特别", "比较", "喜欢", "讨厌", "平时", "经常",
    "一直", "一般", "大概", "可能", "应该", "觉得", "感觉", "其实", "然后",
    "因为", "所以", "但是", "不过", "虽然", "如果", "以及", "还有", "关于",
    "相关", "方面", "一下", "一些", "一个", "一种", "这个", "那个", "这些",
    "那些", "这里", "那里", "什么", "哪些", "怎么", "如何", "请问", "麻烦",
    "帮我", "想要", "想找", "想看", "查找", "搜索", "查询", "总结", "归纳",
    "概括", "列出", "清单", "全部", "多少", "几个", "几篇", "总数", "数量",
    "笔记", "记录", "内容", "事情", "东西", "问题", "意思", "时候", "现在",
    "最近", "以前", "今天", "昨天", "明天", "可以", "需要", "应该", "知道",
    "看看", "说说", "聊聊", "推荐", "介绍", "整理",
)

# Broad identity/regional words demoted/dropped when concrete topic terms are present
_FTS_BROAD_TERMS: Tuple[str, ...] = (
    "广东人", "北京人", "上海人", "四川人", "湖南人", "湖北人", "浙江人", "江苏人",
    "山东人", "福建人", "河南人", "河北人", "东北人", "重庆人", "台湾人", "香港人",
    "中国人", "男生", "女生", "男人", "女人", "年轻人", "老年人", "老人", "小孩",
    "广东", "北京", "上海", "深圳", "广州", "四川", "杭州", "成都", "中国",
)

# Targeted domain expansions for high-value concrete terms
_FTS_QUERY_EXPANSIONS: Dict[str, Tuple[str, ...]] = {
    "煲汤": ("炖汤", "老火汤", "汤谱", "汤"),
    "炖汤": ("煲汤", "老火汤", "汤谱", "汤"),
    "老火汤": ("煲汤", "炖汤", "汤"),
    "喝汤": ("煲汤", "炖汤", "汤"),
    "做菜": ("菜谱", "食谱"),
    "做饭": ("菜谱", "食谱"),
    "菜谱": ("食谱", "做法"),
    "食谱": ("菜谱", "做法"),
}


def _strip_fts_noise_phrases(text: str) -> str:
    """Remove colloquial filler/stop phrases while preserving segment boundaries."""
    s = (text or "").lower()
    for phrase in _FTS_STOP_PHRASES:
        if phrase in s:
            s = s.replace(phrase, " ")
    return s


def _build_fts_match_query(query: str) -> str:
    """
    Build a high-precision FTS5 OR query from user input:
    - Strips colloquial/stop phrases (e.g. 我是 / 还是 / 喜欢 / 请问 / 一下).
    - Drops broad regional/identity terms (e.g. 广东人 / 广东) when concrete topic terms exist.
    - Expands unambiguous cooking/soup terms (e.g. 煲汤 -> 炖汤 / 汤).
    """
    raw_cleaned = (query or "").lower()
    stripped = _strip_fts_noise_phrases(raw_cleaned)

    # Track broad terms separately so we only fall back to them if nothing else remains
    without_broad = stripped
    broad_hits: List[str] = []
    for bt in _FTS_BROAD_TERMS:
        if bt in without_broad:
            broad_hits.append(bt)
            without_broad = without_broad.replace(bt, " ")

    core_text = without_broad if re.search(r"[\u4e00-\u9fffa-z0-9]", without_broad) else stripped

    terms: List[str] = []
    seen: Set[str] = set()

    def _add_term(t: str) -> None:
        tok = (t or "").strip()
        if tok and tok not in seen:
            seen.add(tok)
            terms.append(tok)

    # Keep ASCII words/model numbers intact (high precision)
    for t in _FTS_ALNUM_RE.findall(core_text):
        _add_term(t)

    # Extract CJK terms from cleaned segments (no cross-phrase boundary bigrams)
    for seg in _FTS_CJK_RE.findall(core_text):
        if len(seg) == 1:
            _add_term(seg)
        else:
            for i in range(len(seg) - 1):
                bg = seg[i : i + 2]
                _add_term(bg)
                if bg in _FTS_QUERY_EXPANSIONS:
                    for exp in _FTS_QUERY_EXPANSIONS[bg]:
                        _add_term(exp)
            if seg in _FTS_QUERY_EXPANSIONS:
                for exp in _FTS_QUERY_EXPANSIONS[seg]:
                    _add_term(exp)

    # Fall back to broad terms only if the query contained nothing else
    if not terms and broad_hits:
        for bh in broad_hits:
            if len(bh) >= 2:
                _add_term(bh[:2])

    if not terms:
        return ""
    # Quote each term so hyphens/dots never trigger FTS5 operator syntax errors
    return " OR ".join(f'"{t}"' for t in terms[:24])


# ---------------------------------------------------------------------------
# In-memory Vector Cache (1000-5000 note scale acceleration)
# ---------------------------------------------------------------------------

_CACHE_LOCK = threading.Lock()
_VECTOR_CACHE: Dict[str, Dict[str, Any]] = {}


def _invalidate_vector_cache(db_path: Optional[Path] = None) -> None:
    with _CACHE_LOCK:
        if db_path is None:
            _VECTOR_CACHE.clear()
        else:
            key = str(Path(db_path).resolve())
            _VECTOR_CACHE.pop(key, None)


def _get_cached_vectors(target_db: Path) -> Tuple[List[Dict[str, Any]], List[Dict[str, Any]]]:
    """
    Return cached (plain_entries, enc_entries) with pre-unpacked float vectors
    and precomputed L2 norms. Automatically refreshes if the DB file mtime changes.
    """
    key = str(target_db.resolve())
    try:
        st = target_db.stat()
        stamp = (st.st_mtime_ns, st.st_size)
    except OSError:
        stamp = (0, 0)

    with _CACHE_LOCK:
        entry = _VECTOR_CACHE.get(key)
        if entry is not None and entry.get("stamp") == stamp:
            return entry["plain"], entry["enc"]

    plain_entries: List[Dict[str, Any]] = []
    enc_entries: List[Dict[str, Any]] = []
    conn = _connect(target_db)
    try:
        cursor = conn.execute(
            """
            SELECT c.id, c.rel_path, c.chunk_index, c.title, c.is_encrypted,
                   c.content, c.embedding, n.folder
            FROM rag_chunks c
            LEFT JOIN rag_notes n ON c.rel_path = n.rel_path
            """
        )
        for row in cursor:
            emb = unpack_embedding(row["embedding"])
            if not emb:
                continue
            norm = _vector_norm(emb)
            if row["is_encrypted"] == 1:
                enc_entries.append(
                    {
                        "rel_path": row["rel_path"],
                        "title": row["title"],
                        "folder": _clean_folder(row["folder"]),
                        "embedding": emb,
                        "norm": norm,
                    }
                )
            else:
                plain_entries.append(
                    {
                        "id": row["id"],
                        "rel_path": row["rel_path"],
                        "chunk_index": row["chunk_index"],
                        "title": row["title"],
                        "folder": _clean_folder(row["folder"]),
                        "content": row["content"],
                        "embedding": emb,
                        "norm": norm,
                    }
                )
    finally:
        conn.close()

    with _CACHE_LOCK:
        _VECTOR_CACHE[key] = {
            "stamp": stamp,
            "plain": plain_entries,
            "enc": enc_entries,
        }
    return plain_entries, enc_entries


# ---------------------------------------------------------------------------
# SQLite Database Layer
# ---------------------------------------------------------------------------

def _get_db_path(db_path: Optional[Path] = None) -> Path:
    return Path(db_path) if db_path is not None else RAG_DB_PATH


def _connect(db_path: Optional[Path] = None) -> sqlite3.Connection:
    target = _get_db_path(db_path)
    target.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(str(target), timeout=10.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA foreign_keys=ON;")
    return conn


def init_db(db_path: Optional[Path] = None) -> Path:
    """Initialize SQLite schema for RAG note metadata and chunk embeddings."""
    target = _get_db_path(db_path)
    conn = _connect(target)
    try:
        conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS rag_notes (
                rel_path     TEXT PRIMARY KEY,
                title        TEXT NOT NULL,
                folder       TEXT,
                content_hash TEXT NOT NULL,
                is_encrypted INTEGER NOT NULL DEFAULT 0,
                updated_at   TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS rag_chunks (
                id           INTEGER PRIMARY KEY AUTOINCREMENT,
                rel_path     TEXT NOT NULL,
                chunk_index  INTEGER NOT NULL,
                title        TEXT NOT NULL,
                is_encrypted INTEGER NOT NULL DEFAULT 0,
                content      TEXT NOT NULL DEFAULT '',
                embedding    BLOB NOT NULL,
                FOREIGN KEY (rel_path) REFERENCES rag_notes(rel_path) ON DELETE CASCADE
            );

            CREATE INDEX IF NOT EXISTS idx_rag_chunks_rel_path
                ON rag_chunks(rel_path);
            CREATE INDEX IF NOT EXISTS idx_rag_chunks_encrypted
                ON rag_chunks(is_encrypted);

            CREATE TABLE IF NOT EXISTS rag_memories (
                id         INTEGER PRIMARY KEY AUTOINCREMENT,
                category   TEXT NOT NULL DEFAULT 'fact',
                content    TEXT NOT NULL,
                updated_at TEXT NOT NULL
            );
            """
        )
        # SQLite FTS5 virtual table for hybrid keyword + vector (RRF) search
        try:
            conn.execute(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS rag_fts USING fts5(
                    rel_path UNINDEXED,
                    title,
                    labels,
                    body_tokens,
                    tokenize = 'unicode61'
                );
                """
            )
        except sqlite3.OperationalError:
            pass
        conn.commit()
    finally:
        conn.close()
    return target


# ---------------------------------------------------------------------------
# Ollama HTTP Client (stdlib urllib only)
# ---------------------------------------------------------------------------

def _ollama_request(
    endpoint: str,
    payload: Optional[Dict[str, Any]] = None,
    timeout: float = OLLAMA_TIMEOUT,
) -> Dict[str, Any]:
    url = f"{OLLAMA_BASE_URL}{endpoint}"
    headers = {"Accept": "application/json"}
    data: Optional[bytes] = None
    method = "GET"

    if payload is not None:
        method = "POST"
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json"

    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            if not raw.strip():
                return {}
            return json.loads(raw)
    except urllib.error.HTTPError as exc:
        detail = ""
        try:
            detail = exc.read().decode("utf-8", errors="replace")[:300]
        except Exception:
            pass
        raise OllamaOfflineError(
            f"Ollama HTTP 错误 ({exc.code}) [{url}]: {detail or exc.reason}"
        ) from exc
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        raise OllamaOfflineError(
            f"无法连接本地 Ollama 服务 [{url}]（超时={timeout}s）: {exc}"
        ) from exc
    except json.JSONDecodeError as exc:
        raise OllamaOfflineError(
            f"Ollama 响应不是合法 JSON [{url}]: {exc}"
        ) from exc


def check_ollama_health() -> Dict[str, Any]:
    """Quick connectivity check against Ollama using OLLAMA_TIMEOUT (default 3s)."""
    data = _ollama_request("/api/tags", payload=None, timeout=OLLAMA_TIMEOUT)
    models = [m.get("name", "") for m in data.get("models", []) if isinstance(m, dict)]
    return {
        "ok": True,
        "base_url": OLLAMA_BASE_URL,
        "embed_model": RAG_EMBED_MODEL,
        "chat_model": RAG_CHAT_MODEL,
        "models": models,
    }


def get_embedding(text: str, model: Optional[str] = None) -> List[float]:
    """
    Fetch embedding vector.
    - Default (RAG_EMBED_PROVIDER != 'ollama'): directly call SiliconFlow API (BAAI/bge-m3)
      to avoid waiting 30s on an offline local Ollama node.
    - When RAG_EMBED_PROVIDER=ollama is explicitly set: call local Ollama /api/embeddings.
    """
    if not _use_ollama_embedding():
        return get_cloud_embedding(text, model=model)
    use_model = model or RAG_EMBED_MODEL
    resp = _ollama_request(
        "/api/embeddings",
        payload={"model": use_model, "prompt": text},
        timeout=OLLAMA_EMBED_TIMEOUT,
    )
    vec = resp.get("embedding")
    if not isinstance(vec, list) or not vec:
        raise OllamaOfflineError(
            f"Ollama /api/embeddings 未返回有效向量（model={use_model}）"
        )
    return [float(x) for x in vec]


def _chat_completion(messages: List[Dict[str, str]], model: Optional[str] = None) -> str:
    """Call Ollama /api/chat with stream=false and 60s default timeout."""
    use_model = model or RAG_CHAT_MODEL
    resp = _ollama_request(
        "/api/chat",
        payload={
            "model": use_model,
            "messages": messages,
            "stream": False,
        },
        timeout=OLLAMA_CHAT_TIMEOUT,
    )
    message = resp.get("message")
    if isinstance(message, dict) and isinstance(message.get("content"), str):
        return message["content"].strip()
    raise OllamaOfflineError(
        f"Ollama /api/chat 未返回有效回答（model={use_model}）"
    )


# ---------------------------------------------------------------------------
# SiliconFlow Cloud Fallback Client (OpenAI-compatible, stdlib urllib only)
# ---------------------------------------------------------------------------

def _siliconflow_request(
    endpoint: str,
    payload: Dict[str, Any],
    timeout: float = OLLAMA_CHAT_TIMEOUT,
) -> Dict[str, Any]:
    if not SILICONFLOW_API_KEY:
        raise RuntimeError("未配置 SILICONFLOW_API_KEY，无法调用硅基流动 BAAI/bge-m3 Embedding 接口")
    url = f"{SILICONFLOW_API_BASE}{endpoint}"
    headers = {
        "Accept": "application/json",
        "Content-Type": "application/json",
        "Authorization": f"Bearer {SILICONFLOW_API_KEY}",
    }
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            if not raw.strip():
                return {}
            return json.loads(raw)
    except urllib.error.HTTPError as exc:
        detail = ""
        try:
            detail = exc.read().decode("utf-8", errors="replace")[:300]
        except Exception:
            pass
        raise RuntimeError(
            f"硅基流动 API HTTP 错误 ({exc.code}) [{url}]: {detail or exc.reason}"
        ) from exc
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        raise RuntimeError(
            f"无法连接硅基流动云端服务 [{url}]（超时={timeout}s）: {exc}"
        ) from exc
    except json.JSONDecodeError as exc:
        raise RuntimeError(
            f"硅基流动 API 响应不是合法 JSON [{url}]: {exc}"
        ) from exc


def get_cloud_embedding(text: str, model: Optional[str] = None) -> List[float]:
    """Fetch embedding vector from SiliconFlow OpenAI-compatible /embeddings endpoint."""
    use_model = model or SILICONFLOW_EMBED_MODEL
    resp = _siliconflow_request(
        "/embeddings",
        payload={"model": use_model, "input": text},
        timeout=OLLAMA_EMBED_TIMEOUT,
    )
    items = resp.get("data")
    if isinstance(items, list) and items and isinstance(items[0], dict):
        vec = items[0].get("embedding")
        if isinstance(vec, list) and vec:
            return [float(x) for x in vec]
    raise RuntimeError(f"硅基流动 /embeddings 未返回有效向量（model={use_model}）")


def _cloud_chat_completion(messages: List[Dict[str, str]], model: Optional[str] = None) -> str:
    """
    v2.6.3: Call generic OpenAI-compatible /chat/completions endpoint
    (RAG_LLM_BASE_URL / RAG_LLM_API_KEY / RAG_LLM_MODEL, falling back to SILICONFLOW_*).
    """
    use_key = RAG_LLM_API_KEY
    use_base = RAG_LLM_BASE_URL
    use_model = model or RAG_LLM_MODEL
    if not use_key:
        raise OllamaOfflineError("未配置 RAG_LLM_API_KEY 或 SILICONFLOW_API_KEY，无法调用云端模型")

    url = f"{use_base}/chat/completions"
    headers = {
        "Accept": "application/json",
        "Content-Type": "application/json",
        "Authorization": f"Bearer {use_key}",
    }
    payload = {
        "model": use_model,
        "messages": messages,
        "stream": False,
    }
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=OLLAMA_CHAT_TIMEOUT) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            if not raw.strip():
                raise RuntimeError(f"云端 LLM API 返回空响应 [{url}]")
            body = json.loads(raw)
    except urllib.error.HTTPError as exc:
        detail = ""
        try:
            detail = exc.read().decode("utf-8", errors="replace")[:300]
        except Exception:
            pass
        raise RuntimeError(
            f"云端 LLM API HTTP 错误 ({exc.code}) [{url}]: {detail or exc.reason}"
        ) from exc
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        raise RuntimeError(
            f"无法连接云端 LLM 服务 [{url}]（超时={OLLAMA_CHAT_TIMEOUT}s）: {exc}"
        ) from exc
    except json.JSONDecodeError as exc:
        raise RuntimeError(
            f"云端 LLM API 响应不是合法 JSON [{url}]: {exc}"
        ) from exc

    choices = body.get("choices")
    if isinstance(choices, list) and choices and isinstance(choices[0], dict):
        msg = choices[0].get("message")
        if isinstance(msg, dict) and isinstance(msg.get("content"), str):
            return msg["content"].strip()
    raise RuntimeError(f"云端 LLM /chat/completions 未返回有效回答（model={use_model}）")


# ---------------------------------------------------------------------------
# Text Chunking (for plaintext notes only)
# ---------------------------------------------------------------------------

def _split_oversized_segment(text: str, max_size: int = CHUNK_MAX_SIZE, overlap: int = CHUNK_OVERLAP) -> List[str]:
    text = text.strip()
    if len(text) <= max_size:
        return [text] if text else []
    pieces: List[str] = []
    start = 0
    step = max(1, max_size - overlap)
    while start < len(text):
        end = min(len(text), start + max_size)
        piece = text[start:end].strip()
        if piece:
            pieces.append(piece)
        if end >= len(text):
            break
        start += step
    return pieces


def chunk_markdown_body(
    body: str,
    target_size: int = CHUNK_TARGET_SIZE,
    max_size: int = CHUNK_MAX_SIZE,
    overlap: int = CHUNK_OVERLAP,
) -> List[str]:
    """
    Split plaintext Markdown body into chunks by headings and paragraphs.
    Targets ~400-500 chars per chunk with ~50 chars overlap between adjacent chunks.
    """
    cleaned = (body or "").replace("\r\n", "\n").replace("\r", "\n").strip()
    if not cleaned:
        return []

    # Step 1: Split into logical sections/paragraphs along blank lines and headings
    raw_lines = cleaned.split("\n")
    segments: List[str] = []
    buf: List[str] = []

    for line in raw_lines:
        is_heading = bool(HEADING_RE.match(line))
        is_blank = not line.strip()
        if is_heading and buf:
            seg = "\n".join(buf).strip()
            if seg:
                segments.append(seg)
            buf = [line]
        elif is_blank:
            if buf:
                seg = "\n".join(buf).strip()
                if seg:
                    segments.append(seg)
                buf = []
        else:
            buf.append(line)

    if buf:
        seg = "\n".join(buf).strip()
        if seg:
            segments.append(seg)

    # Step 2: Expand any segment that exceeds max_size
    normalized_segments: List[str] = []
    for seg in segments:
        if len(seg) > max_size:
            normalized_segments.extend(_split_oversized_segment(seg, max_size=max_size, overlap=overlap))
        else:
            normalized_segments.append(seg)

    # Step 3: Greedily merge segments up to target_size/max_size with overlap
    chunks: List[str] = []
    current = ""

    for seg in normalized_segments:
        if not current:
            current = seg
            continue

        candidate_len = len(current) + 2 + len(seg)
        if candidate_len <= max_size and (len(current) < CHUNK_MIN_SIZE or candidate_len <= target_size):
            current = f"{current}\n\n{seg}"
        else:
            chunks.append(current)
            tail = current[-overlap:].lstrip() if overlap > 0 and len(current) > overlap else ""
            if tail and len(tail) + 1 + len(seg) <= max_size:
                current = f"{tail}\n{seg}"
            else:
                current = seg

    if current:
        chunks.append(current)

    return chunks


def chunk_markdown_with_headings(
    body: str,
    target_size: int = CHUNK_TARGET_SIZE,
    max_size: int = CHUNK_MAX_SIZE,
    overlap: int = CHUNK_OVERLAP,
) -> List[Tuple[Optional[str], str]]:
    """
    Heading-aware semantic chunker:
    - Short notes (<= CHUNK_MAX_SIZE, e.g. ~100 chars) stay intact as a single chunk.
    - Long notes / multi-topic lists split primarily along Markdown # / ## / ### headings,
      attaching the owning heading to each chunk for ``标题：{title} > {heading}`` metadata.
    - Any section exceeding CHUNK_MAX_SIZE falls back to ``chunk_markdown_body()``.
    """
    cleaned = (body or "").replace("\r\n", "\n").replace("\r", "\n").strip()
    if not cleaned:
        return []

    # Fast path: short note stays as a single unsplit chunk
    if len(cleaned) <= max_size:
        first_line = cleaned.split("\n", 1)[0]
        m = SEMANTIC_HEADING_RE.match(first_line)
        heading = m.group(2).strip() if m else None
        return [(heading, cleaned)]

    sections: List[Tuple[Optional[str], List[str]]] = []
    current_heading: Optional[str] = None
    buf: List[str] = []

    for line in cleaned.split("\n"):
        m = SEMANTIC_HEADING_RE.match(line)
        if m:
            if buf:
                sec_text = "\n".join(buf).strip()
                if sec_text:
                    sections.append((current_heading, buf))
            current_heading = m.group(2).strip() or None
            buf = [line]
        else:
            buf.append(line)

    if buf:
        sec_text = "\n".join(buf).strip()
        if sec_text:
            sections.append((current_heading, buf))

    result: List[Tuple[Optional[str], str]] = []
    for heading, lines in sections:
        sec_text = "\n".join(lines).strip()
        if not sec_text:
            continue
        if len(sec_text) <= max_size:
            result.append((heading, sec_text))
        else:
            sub_chunks = chunk_markdown_body(
                sec_text,
                target_size=target_size,
                max_size=max_size,
                overlap=overlap,
            )
            for sc in sub_chunks:
                result.append((heading, sc))
    return result


# ---------------------------------------------------------------------------
# Incremental Indexing
# ---------------------------------------------------------------------------

_INDEX_LOCK = threading.Lock()


def build_or_update_index(db_path: Optional[Path] = None) -> Dict[str, Any]:
    """
    Thread-safe wrapper around incremental indexing to prevent concurrent SQLite writes.
    """
    with _INDEX_LOCK:
        return _build_or_update_index_locked(db_path=db_path)


def _build_or_update_index_locked(db_path: Optional[Path] = None) -> Dict[str, Any]:
    """
    Incrementally index all notes under NOTES_MD_DIR into SQLite.

    - Reuses ``iter_md_files()`` and ``parse_markdown_file()`` (which calls
      ``detect_encryption_version()``) from ``backend.main``.
    - Skips soft-deleted notes (``deleted: true``) and cleans their DB rows.
    - Uses SHA-256 of raw file bytes to skip unchanged notes.
    - Encrypted notes (private: true / v1 / v2): NEVER read/chunk/embed body;
      embeds only plaintext title (and folder if present), stores content="".
    """
    # Lazy import to avoid circular import with backend.main at module load time
    from backend.main import iter_md_files, parse_markdown_file

    target_db = init_db(db_path)
    conn = _connect(target_db)

    indexed = 0
    encrypted_indexed = 0
    skipped = 0
    deleted_removed = 0
    errors: List[str] = []
    active_rel_paths: Set[str] = set()

    try:
        existing_hashes: Dict[str, str] = {}
        for row in conn.execute("SELECT rel_path, content_hash FROM rag_notes"):
            existing_hashes[row["rel_path"]] = row["content_hash"]

        for file_path, rel_folder in iter_md_files():
            try:
                # v3: 带标题级语义切块 + FTS5 全文索引版本盐
                content_hash = f"meta_v3:{_compute_file_sha256(file_path)}"
                note = parse_markdown_file(file_path, rel_folder)
            except Exception as exc:
                errors.append(f"{file_path.name}: {exc}")
                continue

            if note.get("deleted"):
                # Soft-deleted notes are excluded from active_rel_paths and cleaned up below
                continue

            rel_path = note["rel_path"]
            active_rel_paths.add(rel_path)

            if existing_hashes.get(rel_path) == content_hash:
                skipped += 1
                continue

            title = (note.get("title") or file_path.stem or "Untitled").strip()
            folder = _clean_folder(note.get("folder"))
            raw_labels = note.get("labels") or []
            tags_str = "、".join(str(t).strip() for t in raw_labels if str(t).strip()) or "无"
            updated_at = str(note.get("updated") or note.get("modified") or "").strip() or "未知"
            enc_ver = note.get("encryption_version", "none")
            is_encrypted = 1 if (note.get("private") or enc_ver in ("v1", "v2")) else 0

            meta_header = (
                f"标题：{title}\n"
                f"标签：{tags_str}\n"
                f"时间：{updated_at}"
            )
            if folder:
                meta_header += f"\n文件夹：{folder}"

            rows_to_insert: List[Tuple[str, int, str, int, str, bytes]] = []

            if is_encrypted == 1:
                # Privacy rule: NEVER read/embed encrypted body; embed plaintext metadata only.
                embed_text = meta_header
                vec = get_embedding(embed_text)
                rows_to_insert.append(
                    (rel_path, 0, title, 1, "", pack_embedding(vec))
                )
                fts_body_tokens = ""
            else:
                body = note.get("body") or ""
                heading_chunks = chunk_markdown_with_headings(body)
                if not heading_chunks:
                    embed_text = f"{meta_header}\n正文："
                    vec = get_embedding(embed_text)
                    rows_to_insert.append(
                        (rel_path, 0, title, 0, embed_text, pack_embedding(vec))
                    )
                else:
                    for idx, (sub_heading, chunk_text) in enumerate(heading_chunks):
                        if sub_heading and sub_heading != title:
                            chunk_header = (
                                f"标题：{title} > {sub_heading}\n"
                                f"标签：{tags_str}\n"
                                f"时间：{updated_at}"
                            )
                            if folder:
                                chunk_header += f"\n文件夹：{folder}"
                        else:
                            chunk_header = meta_header
                        embed_text = f"{chunk_header}\n正文：{chunk_text}"
                        vec = get_embedding(embed_text)
                        rows_to_insert.append(
                            (rel_path, idx, title, 0, embed_text, pack_embedding(vec))
                        )
                fts_body_tokens = _tokenize_for_fts(body)

            now_iso = _utc_now_iso()
            conn.execute("DELETE FROM rag_chunks WHERE rel_path = ?", (rel_path,))
            conn.execute(
                """
                INSERT INTO rag_notes (rel_path, title, folder, content_hash, is_encrypted, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(rel_path) DO UPDATE SET
                    title = excluded.title,
                    folder = excluded.folder,
                    content_hash = excluded.content_hash,
                    is_encrypted = excluded.is_encrypted,
                    updated_at = excluded.updated_at
                """,
                (rel_path, title, folder, content_hash, is_encrypted, now_iso),
            )
            conn.executemany(
                """
                INSERT INTO rag_chunks (rel_path, chunk_index, title, is_encrypted, content, embedding)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                rows_to_insert,
            )
            try:
                conn.execute("DELETE FROM rag_fts WHERE rel_path = ?", (rel_path,))
                conn.execute(
                    "INSERT INTO rag_fts (rel_path, title, labels, body_tokens) VALUES (?, ?, ?, ?)",
                    (
                        rel_path,
                        _tokenize_for_fts(title),
                        _tokenize_for_fts(tags_str),
                        fts_body_tokens,
                    ),
                )
            except sqlite3.OperationalError:
                pass
            conn.commit()

            indexed += 1
            if is_encrypted == 1:
                encrypted_indexed += 1

        # Clean up records for notes deleted from disk or soft-deleted
        stale_paths = [rp for rp in existing_hashes.keys() if rp not in active_rel_paths]
        if stale_paths:
            conn.executemany("DELETE FROM rag_chunks WHERE rel_path = ?", [(p,) for p in stale_paths])
            conn.executemany("DELETE FROM rag_notes WHERE rel_path = ?", [(p,) for p in stale_paths])
            try:
                conn.executemany("DELETE FROM rag_fts WHERE rel_path = ?", [(p,) for p in stale_paths])
            except sqlite3.OperationalError:
                pass
            conn.commit()
            deleted_removed = len(stale_paths)

        if indexed > 0 or deleted_removed > 0:
            _invalidate_vector_cache(target_db)

        return {
            "db_path": str(target_db),
            "indexed": indexed,
            "encrypted_indexed": encrypted_indexed,
            "skipped": skipped,
            "deleted_removed": deleted_removed,
            "total_active": len(active_rel_paths),
            "errors": errors,
        }
    finally:
        conn.close()


# ---------------------------------------------------------------------------
# Vector Search & RAG Q&A
# ---------------------------------------------------------------------------

def search_notes(
    query: str,
    top_k: int = 5,
    enc_top_k: int = 3,
    enc_threshold: Optional[float] = None,
    db_path: Optional[Path] = None,
    allow_cloud_fallback: bool = False,
    prefer_cloud: bool = False,
) -> Dict[str, Any]:
    """
    Search plaintext note chunks and encrypted note titles separately by cosine similarity.
    Uses local Ollama first unless ``prefer_cloud=True``. If ``allow_cloud_fallback=True``
    and local Ollama fails while ``SILICONFLOW_API_KEY`` is configured, falls back to
    SiliconFlow /embeddings.
    """
    q = (query or "").strip()
    if not q:
        return {"query": "", "results": [], "encrypted_hints": [], "engine": "local"}

    target_db = init_db(db_path)
    if not _use_ollama_embedding():
        query_vec = get_cloud_embedding(q)
        embed_engine = "cloud"
    elif prefer_cloud and is_cloud_configured():
        query_vec = get_cloud_embedding(q)
        embed_engine = "cloud"
    else:
        embed_engine = "local"
        try:
            query_vec = get_embedding(q)
        except OllamaOfflineError:
            _mark_local_ollama_offline()
            if allow_cloud_fallback and is_cloud_configured():
                query_vec = get_cloud_embedding(q)
                embed_engine = "cloud"
            else:
                raise

    plain_entries, enc_entries = _get_cached_vectors(target_db)
    query_norm = _vector_norm(query_vec)

    plain_matches: List[Dict[str, Any]] = []
    enc_matches: List[Dict[str, Any]] = []

    for row in plain_entries:
        score = _cosine_with_norms(query_vec, query_norm, row["embedding"], row["norm"])
        plain_matches.append(
            {
                "id": row["id"],
                "rel_path": row["rel_path"],
                "chunk_index": row["chunk_index"],
                "title": row["title"],
                "folder": row["folder"],
                "content": row["content"],
                "score": round(score, 4),
            }
        )

    for row in enc_entries:
        score = _cosine_with_norms(query_vec, query_norm, row["embedding"], row["norm"])
        enc_matches.append(
            {
                "rel_path": row["rel_path"],
                "title": row["title"],
                "folder": row["folder"],
                "score": round(score, 4),
            }
        )

    plain_matches.sort(key=lambda x: x["score"], reverse=True)

    # Best chunk per note for vector ranking
    vec_best_by_path: Dict[str, Dict[str, Any]] = {}
    vec_rank_by_path: Dict[str, int] = {}
    for m in plain_matches:
        rp = m["rel_path"]
        if rp not in vec_best_by_path:
            vec_best_by_path[rp] = m
            vec_rank_by_path[rp] = len(vec_rank_by_path) + 1

    # FTS5 keyword recall (BM25 weighted: title=4.0, labels=2.5, body=1.0)
    fts_rank_by_path: Dict[str, int] = {}
    fts_query = _build_fts_match_query(q)
    if fts_query:
        conn = _connect(target_db)
        try:
            rows = conn.execute(
                """
                SELECT rel_path, bm25(rag_fts, 4.0, 2.5, 1.0) AS rank_score
                FROM rag_fts
                WHERE rag_fts MATCH ?
                ORDER BY rank_score ASC
                LIMIT ?
                """,
                (fts_query, max(20, top_k * 3)),
            ).fetchall()
            for idx, r in enumerate(rows, start=1):
                rp = r["rel_path"]
                if rp in vec_best_by_path and rp not in fts_rank_by_path:
                    fts_rank_by_path[rp] = idx
        except sqlite3.OperationalError:
            pass
        finally:
            conn.close()

    # Tightened noise filtering:
    # - Vector-only hits must meet max(RAG_PLAIN_MIN_SCORE, max_plain_score - RAG_PLAIN_REL_MARGIN).
    # - FTS5 hits no longer blindly bypass relevance checks: they must either pass RAG_FTS_MIN_SCORE
    #   or be a top-3 exact keyword hit.
    max_plain_score = plain_matches[0]["score"] if plain_matches else None
    effective_plain_threshold = (
        max(RAG_PLAIN_MIN_SCORE, max_plain_score - RAG_PLAIN_REL_MARGIN)
        if max_plain_score is not None
        else RAG_PLAIN_MIN_SCORE
    )

    candidate_paths: Set[str] = set()
    for rp, f_rank in fts_rank_by_path.items():
        vec_score = vec_best_by_path[rp]["score"]
        if vec_score >= RAG_FTS_MIN_SCORE or f_rank <= 3:
            candidate_paths.add(rp)
    for m in plain_matches:
        if m["score"] >= effective_plain_threshold:
            candidate_paths.add(m["rel_path"])

    # RRF (Reciprocal Rank Fusion) ranking
    fused_results: List[Dict[str, Any]] = []
    for rp in candidate_paths:
        base_item = dict(vec_best_by_path[rp])
        rrf = 0.0
        v_rank = vec_rank_by_path.get(rp)
        f_rank = fts_rank_by_path.get(rp)
        if v_rank is not None:
            rrf += 1.0 / (RAG_RRF_K + v_rank)
        if f_rank is not None:
            rrf += 1.0 / (RAG_RRF_K + f_rank)
        base_item["rrf_score"] = round(rrf, 6)
        if f_rank is not None:
            base_item["fts_hit"] = True
        fused_results.append(base_item)

    fused_results.sort(key=lambda x: (x["rrf_score"], x["score"]), reverse=True)

    # When all results are weak (no strong vector match and no FTS5 hit), cap at RAG_WEAK_MAX_RESULTS
    # so the prompt and UI aren't flooded with 10 unrelated weak-relevance notes.
    effective_limit = max(0, top_k)
    if max_plain_score is not None and max_plain_score < RAG_WEAK_TOP_SCORE_THRESHOLD:
        has_strong_fts = any(bool(item.get("fts_hit")) for item in fused_results[:effective_limit])
        if not has_strong_fts:
            effective_limit = min(effective_limit, RAG_WEAK_MAX_RESULTS)

    base_threshold = RAG_ENCRYPTED_MIN_SCORE if enc_threshold is None else enc_threshold
    effective_enc_threshold = base_threshold
    if max_plain_score is not None:
        effective_enc_threshold = max(base_threshold, max_plain_score - RAG_ENCRYPTED_REL_MARGIN)

    enc_matches = [m for m in enc_matches if m["score"] >= effective_enc_threshold]
    enc_matches.sort(key=lambda x: x["score"], reverse=True)

    return {
        "query": q,
        "results": fused_results[:effective_limit],
        "encrypted_hints": enc_matches[: max(0, enc_top_k)],
        "engine": embed_engine,
    }


# v2.6.2: 标签直查与元数据聚合预算控制（防止单篇过长或总上下文溢出）
TAG_DIRECT_BODY_CHAR_LIMIT = max(150, int(os.environ.get("RAG_TAG_BODY_LIMIT", "600")))
TAG_DIRECT_TOTAL_CHAR_LIMIT = max(2000, int(os.environ.get("RAG_TAG_TOTAL_LIMIT", "12000")))


# v2.6.4: 数量/枚举意图与语义归纳意图关键词 + 默认自由语义召回 Top-K
RAG_TOP_K = max(1, int(os.environ.get("RAG_TOP_K", "10")))
_COUNT_KEYWORDS = ("多少", "几个", "几篇", "总数", "数量")
_LIST_KEYWORDS = ("列出", "有哪些", "清单", "全部", "分别")
_COUNT_OR_LIST_KEYWORDS = _COUNT_KEYWORDS + _LIST_KEYWORDS
_SEMANTIC_SUMMARY_KEYWORDS = (
    "总结", "归纳", "摘要", "概括", "分析", "对比", "提取", "抽取",
    "人名", "姓名", "名单", "是谁", "人员", "重点", "建议", "结论",
    "详情", "内容", "主要", "怎么", "为什么",
    "特别", "尤其", "其中", "分别", "菜谱", "食谱",
)
RAG_HISTORY_MAX_TURNS = 8
RAG_HISTORY_ITEM_CHAR_LIMIT = 400
RAG_MEMORY_CATEGORIES = ("fact", "preference", "correction")


def _is_count_or_list_intent(query: str) -> bool:
    q = (query or "").strip().lower()
    return any(k in q for k in _COUNT_OR_LIST_KEYWORDS)


def _is_list_intent(query: str) -> bool:
    q = (query or "").strip().lower()
    return any(k in q for k in _LIST_KEYWORDS)


def _needs_semantic_summary(query: str) -> bool:
    q = (query or "").strip().lower()
    return any(k in q for k in _SEMANTIC_SUMMARY_KEYWORDS)


def _normalize_history(history: Optional[List[Dict[str, Any]]]) -> List[Dict[str, str]]:
    """Keep the most recent RAG_HISTORY_MAX_TURNS Q&A turns, truncated safely for prompt budget."""
    if not history or not isinstance(history, list):
        return []
    cleaned: List[Dict[str, str]] = []
    for item in history[-RAG_HISTORY_MAX_TURNS:]:
        if not isinstance(item, dict):
            continue
        q_text = str(item.get("question") or item.get("q") or "").strip()
        a_text = str(item.get("answer") or item.get("a") or "").strip()
        if q_text and a_text:
            cleaned.append({
                "question": q_text[:RAG_HISTORY_ITEM_CHAR_LIMIT],
                "answer": a_text[:RAG_HISTORY_ITEM_CHAR_LIMIT],
            })
        elif item.get("role") in ("user", "assistant") and item.get("content"):
            role = item["role"]
            txt = str(item["content"]).strip()[:RAG_HISTORY_ITEM_CHAR_LIMIT]
            if txt:
                if role == "user":
                    cleaned.append({"question": txt, "answer": ""})
                elif cleaned and not cleaned[-1]["answer"]:
                    cleaned[-1]["answer"] = txt
    return cleaned[-RAG_HISTORY_MAX_TURNS:]


def _build_deterministic_tag_answer(tag_direct: Dict[str, Any], query: str = "") -> str:
    """
    v2.6.4: Split pure count queries vs full listing queries.
    - Pure count (contains 多少/几个/几篇/总数/数量 and NO 列出/有哪些/清单/全部/分别):
      return one concise sentence without dumping all titles.
    - Listing intent: return header + full numbered title list (newest first).
    """
    label_str = "、".join(tag_direct["matched_labels"])
    total = tag_direct["total_count"]
    plain_count = tag_direct["plain_count"]
    enc_count = tag_direct["encrypted_count"]
    want_list = _is_list_intent(query) or (not any(k in (query or "").strip().lower() for k in _COUNT_KEYWORDS))
    if not want_list:
        return f"根据标签「{label_str}」全量统计，共有 **{total} 篇**笔记（其中明文 {plain_count} 篇，加密 {enc_count} 篇）。"
    lines = [
        f"根据标签「{label_str}」全量统计，共有 **{total} 篇**笔记（其中明文 {plain_count} 篇，加密 {enc_count} 篇）：",
        "",
    ]
    lines.extend(tag_direct.get("summary_lines") or [])
    return "\n".join(lines).strip()


def _query_contains_label(query_lower: str, label_raw: str) -> bool:
    """Case-insensitive check whether query mentions a note label."""
    lbl = label_raw.strip().lower()
    if not lbl:
        return False
    # For very short pure-ASCII alphanumeric labels (e.g. "ai", "v2"), require word boundaries
    # to avoid accidental substring hits inside unrelated English words.
    if len(lbl) <= 2 and lbl.isascii() and lbl.isalnum():
        return re.search(rf"(?<![a-z0-9]){re.escape(lbl)}(?![a-z0-9])", query_lower) is not None
    return lbl in query_lower


_TAG_SYNONYM_GROUPS: Tuple[Tuple[str, ...], ...] = (
    ("美食", "食物", "食品", "饮食", "菜谱", "食谱", "做饭", "做菜", "烹饪", "料理", "下厨", "好吃", "餐厅", "探店", "吃货", "小吃", "甜点", "饮品", "烘焙", "recipe", "food"),
    ("工作", "办公", "职场", "上班", "项目", "业务", "会议", "周报", "复盘", "work"),
    ("学习", "读书", "阅读", "书单", "课程", "教程", "知识", "复盘", "study", "reading"),
    ("健康", "医疗", "医院", "健身", "运动", "体检", "养生", "疾病", "药品", "锻炼", "health"),
    ("旅行", "旅游", "出行", "攻略", "景点", "酒店", "机票", "自驾", "游记", "travel"),
    ("理财", "财务", "记账", "消费", "预算", "投资", "省钱", "赚钱", "开销", "finance"),
    ("技术", "编程", "代码", "开发", "程序", "运维", "软件", "硬件", "服务器", "nas", "docker", "ai", "tech"),
    ("家庭", "家人", "生活", "日常", "家务", "装修", "亲子", "育儿", "family"),
    ("购物", "清单", "买", "订单", "快递", "好物", "shopping"),
)


def _match_label_keys_by_synonyms(query_lower: str, label_display_map: Dict[str, str]) -> List[str]:
    """Match existing vault labels whose synonym group overlaps terms in ``query_lower``."""
    matched: List[str] = []
    seen: Set[str] = set()
    for group in _TAG_SYNONYM_GROUPS:
        query_hits = any(_query_contains_label(query_lower, term) for term in group)
        if not query_hits:
            continue
        group_lower = {term.lower() for term in group}
        for key, disp in label_display_map.items():
            if key in seen:
                continue
            disp_lower = disp.strip().lower()
            if disp_lower in group_lower or any(term in disp_lower for term in group_lower if len(term) >= 2):
                matched.append(key)
                seen.add(key)
    return matched


def _match_labels_with_llm(
    query: str,
    available_labels: List[str],
    prefer_cloud: bool = False,
) -> List[str]:
    """Fallback semantic matcher for count/list queries when exact & synonym matching miss."""
    if not query or not available_labels:
        return []
    label_set_lower = {lbl.strip().lower(): lbl.strip().lower() for lbl in available_labels if lbl.strip()}
    if not label_set_lower:
        return []
    labels_preview = "、".join(available_labels[:120])
    messages = [
        {
            "role": "system",
            "content": (
                "你是标签匹配器。请从用户提供的【现有标签列表】中选出与【用户问题】语义最相关的标签（最多 3 个）。"
                "严格只输出合法 JSON：{\"labels\": [\"标签1\"]}；如果没有明显相关的标签，返回 {\"labels\": []}。"
                "严禁编造不在列表中的标签。"
            ),
        },
        {
            "role": "user",
            "content": f"【现有标签列表】\n{labels_preview}\n\n【用户问题】\n{query}",
        },
    ]
    try:
        raw, _ = _call_llm_with_fallback(messages, prefer_cloud=prefer_cloud)
        parsed = _parse_json_object(raw)
        raw_labels = parsed.get("labels")
        if not isinstance(raw_labels, list):
            return []
        result: List[str] = []
        for item in raw_labels:
            k = str(item or "").strip().lower()
            if k in label_set_lower and k not in result:
                result.append(k)
        return result[:3]
    except Exception:
        return []


def _match_and_collect_tag_notes(query: str, prefer_cloud: bool = False, allow_llm: bool = False) -> Optional[Dict[str, Any]]:
    """
    v2.6.2+: Scan all active notes for labels mentioned in ``query`` (case-insensitive),
    falling back to synonym groups (e.g. 食物/菜谱 -> 美食) and optional LLM label matching
    for count/list queries.
    When matched, return exact total counts, full title list, and truncated plaintext
    snippets so the LLM never misses notes/names due to vector truncation.
    Encrypted notes ONLY expose plaintext metadata (title/labels/updated_at).
    """
    q_lower = (query or "").strip().lower()
    if not q_lower:
        return None

    from backend.main import iter_md_files, parse_markdown_file

    active_notes: List[Dict[str, Any]] = []
    label_display_map: Dict[str, str] = {}

    for file_path, rel_folder in iter_md_files():
        try:
            note = parse_markdown_file(file_path, rel_folder)
        except Exception:
            continue
        if note.get("deleted"):
            continue
        raw_labels = [str(t).strip() for t in (note.get("labels") or []) if str(t).strip()]
        for lbl in raw_labels:
            key = lbl.lower()
            if key not in label_display_map:
                label_display_map[key] = lbl
        note["_clean_labels"] = raw_labels
        note["_title_clean"] = (note.get("title") or file_path.stem or "Untitled").strip()
        active_notes.append(note)

    if not label_display_map:
        return None

    matched_keys = [
        k for k, disp in label_display_map.items()
        if _query_contains_label(q_lower, disp)
    ]
    if not matched_keys:
        matched_keys = _match_label_keys_by_synonyms(q_lower, label_display_map)
    if not matched_keys and allow_llm and _is_count_or_list_intent(query):
        matched_keys = _match_labels_with_llm(
            query,
            list(label_display_map.values()),
            prefer_cloud=prefer_cloud,
        )
    if not matched_keys:
        return None

    # Prefer longer, more specific label names first (cap at 5 matched labels)
    matched_keys.sort(key=lambda k: len(label_display_map[k]), reverse=True)
    matched_keys = matched_keys[:5]
    matched_key_set = set(matched_keys)
    matched_names = [label_display_map[k] for k in matched_keys]

    matched_notes: List[Dict[str, Any]] = []
    for n in active_notes:
        note_keys = {lbl.lower() for lbl in n["_clean_labels"]}
        if note_keys & matched_key_set:
            matched_notes.append(n)

    if not matched_notes:
        return None

    # Sort newest updated first for predictable, complete listings
    matched_notes.sort(
        key=lambda n: str(n.get("updated") or n.get("modified") or ""),
        reverse=True,
    )

    plain_sources: List[Dict[str, Any]] = []
    encrypted_hints: List[Dict[str, Any]] = []
    summary_lines: List[str] = []
    detail_blocks: List[str] = []
    used_chars = 0

    for idx, n in enumerate(matched_notes, start=1):
        title = n["_title_clean"]
        folder = _clean_folder(n.get("folder"))
        rel_path = n.get("rel_path") or ""
        tags_str = "、".join(n["_clean_labels"]) or "无"
        updated_at = str(n.get("updated") or n.get("modified") or "").strip() or "未知"
        enc_ver = n.get("encryption_version", "none")
        is_enc = bool(n.get("private") or enc_ver in ("v1", "v2"))
        folder_suffix = f"（文件夹：{folder}）" if folder else ""

        if is_enc:
            summary_lines.append(
                f"{idx}. 《{title}》{folder_suffix} [标签：{tags_str} | 时间：{updated_at}]（加密笔记，未读取正文）"
            )
            encrypted_hints.append(
                {
                    "rel_path": rel_path,
                    "title": title,
                    "folder": folder,
                    "score": 1.0,
                }
            )
        else:
            summary_lines.append(
                f"{idx}. 《{title}》{folder_suffix} [标签：{tags_str} | 时间：{updated_at}]"
            )
            body_raw = (n.get("body") or "").strip()
            if len(body_raw) > TAG_DIRECT_BODY_CHAR_LIMIT:
                body_snippet = body_raw[:TAG_DIRECT_BODY_CHAR_LIMIT].rstrip() + "…（后续已截断）"
            else:
                body_snippet = body_raw or "（无正文内容）"

            block = (
                f"[{idx}] 标题：《{title}》{folder_suffix}\n"
                f"标签：{tags_str}\n"
                f"时间：{updated_at}\n"
                f"正文：{body_snippet}"
            )
            if used_chars + len(block) <= TAG_DIRECT_TOTAL_CHAR_LIMIT:
                detail_blocks.append(block)
                used_chars += len(block)

            plain_sources.append(
                {
                    "id": -idx,
                    "rel_path": rel_path,
                    "chunk_index": 0,
                    "title": title,
                    "folder": folder,
                    "content": block,
                    "score": 1.0,
                }
            )

    plain_count = len(plain_sources)
    enc_count = len(encrypted_hints)
    total_count = len(matched_notes)
    tags_header = "、".join(f"「{name}」" for name in matched_names)

    context_text = (
        f"命中标签：{tags_header}\n"
        f"精确统计：共 {total_count} 篇笔记（其中明文 {plain_count} 篇，加密 {enc_count} 篇）\n\n"
        f"【完整笔记标题清单（共 {total_count} 篇，不得遗漏）】\n"
        + "\n".join(summary_lines)
    )
    if detail_blocks:
        context_text += (
            "\n\n【命中标签的明文笔记核心内容】\n"
            + "\n\n---\n\n".join(detail_blocks)
        )
        if len(detail_blocks) < plain_count:
            context_text += (
                f"\n\n（注：为控制上下文长度，仅附带前 {len(detail_blocks)} 篇明文正文，完整 {total_count} 篇标题已列于上方。）"
            )

    return {
        "matched_labels": matched_names,
        "total_count": total_count,
        "plain_count": plain_count,
        "encrypted_count": enc_count,
        "summary_lines": summary_lines,
        "context_text": context_text,
        "sources": plain_sources,
        "encrypted_hints": encrypted_hints,
    }


def _call_llm_with_fallback(
    messages: List[Dict[str, str]],
    prefer_cloud: bool = False,
) -> Tuple[str, str]:
    """Call local Ollama chat or cloud OpenAI-compatible API with fallback."""
    if prefer_cloud:
        return _cloud_chat_completion(messages), "cloud"
    try:
        return _chat_completion(messages), "local"
    except OllamaOfflineError:
        _mark_local_ollama_offline()
        if is_cloud_configured():
            return _cloud_chat_completion(messages), "cloud"
        raise


def _rewrite_query_with_history(
    query: str,
    history: List[Dict[str, str]],
    prefer_cloud: bool = False,
) -> str:
    """
    Lightweight Query Rewrite for multi-turn RAG:
    Resolve pronouns/ellipses in ``query`` using recent conversation turns so
    vector search finds the right notes. Falls back to original ``query`` on any error.
    """
    q = (query or "").strip()
    if not q or not history:
        return q

    recent = history[-4:]
    lines: List[str] = []
    for idx, turn in enumerate(recent, start=1):
        if turn.get("question"):
            lines.append(f"用户{idx}: {turn['question']}")
        if turn.get("answer"):
            lines.append(f"助手{idx}: {turn['answer'][:200]}")

    messages = [
        {
            "role": "system",
            "content": (
                "你是检索词改写助手。请结合对话历史，将用户的【最新问题】改写为一个语义完整、"
                "独立可检索的中文查询句（补全指代词如“它/这个/上面/那篇”等）。"
                "如果最新问题已经独立完整，则原样输出。"
                "严禁回答问题，严禁添加引号或任何解释，只输出改写后的查询词。"
            ),
        },
        {
            "role": "user",
            "content": (
                "【对话历史】\n"
                + "\n".join(lines)
                + f"\n\n【最新问题】\n{q}\n\n改写后的独立查询："
            ),
        },
    ]
    try:
        rewritten, _ = _call_llm_with_fallback(messages, prefer_cloud=prefer_cloud)
        candidate = (rewritten or "").strip().strip('"').strip("'").strip("“”")
        candidate = re.sub(r"^(改写后的独立查询|独立查询|查询)[:：]\s*", "", candidate).strip()
        if not candidate or len(candidate) > 300:
            return q
        return candidate
    except Exception:
        return q


# ---------------------------------------------------------------------------
# Cross-Conversation Long-Term Memory (SQLite rag_memories)
# ---------------------------------------------------------------------------

def list_memories(db_path: Optional[Path] = None) -> List[Dict[str, Any]]:
    """Return all long-term memories ordered by most recently updated."""
    target_db = init_db(db_path)
    conn = _connect(target_db)
    try:
        rows = conn.execute(
            "SELECT id, category, content, updated_at FROM rag_memories ORDER BY updated_at DESC, id DESC"
        ).fetchall()
        return [
            {
                "id": int(row["id"]),
                "category": str(row["category"] or "fact"),
                "content": str(row["content"] or ""),
                "updated_at": str(row["updated_at"] or ""),
            }
            for row in rows
        ]
    finally:
        conn.close()


def delete_memory(memory_id: int, db_path: Optional[Path] = None) -> bool:
    """Delete a long-term memory by ID. Returns True if a row was deleted."""
    target_db = init_db(db_path)
    conn = _connect(target_db)
    try:
        cur = conn.execute("DELETE FROM rag_memories WHERE id = ?", (int(memory_id),))
        conn.commit()
        return cur.rowcount > 0
    finally:
        conn.close()


def _parse_json_object(raw_text: str) -> Dict[str, Any]:
    """Extract and parse a JSON object from LLM output, stripping optional code fences."""
    cleaned = (raw_text or "").strip()
    cleaned = re.sub(r"^```(?:json)?\s*", "", cleaned, flags=re.IGNORECASE)
    cleaned = re.sub(r"\s*```$", "", cleaned).strip()
    try:
        parsed = json.loads(cleaned)
        return parsed if isinstance(parsed, dict) else {}
    except json.JSONDecodeError:
        match = re.search(r"\{.*\}", cleaned, re.DOTALL)
        if not match:
            return {}
        try:
            parsed = json.loads(match.group(0))
            return parsed if isinstance(parsed, dict) else {}
        except json.JSONDecodeError:
            return {}


def extract_memories_from_history(
    history: Optional[List[Dict[str, Any]]],
    db_path: Optional[Path] = None,
) -> Dict[str, Any]:
    """
    Analyze a conversation transcript with the LLM and persist only durable
    new facts, user preferences, or corrections into SQLite ``rag_memories``.
    Ordinary one-off queries are ignored.
    """
    norm_history = _normalize_history(history)
    if not norm_history:
        return {"added": [], "updated": [], "skipped": True, "reason": "no_history"}

    existing = list_memories(db_path=db_path)
    existing_by_id: Dict[int, Dict[str, Any]] = {m["id"]: m for m in existing}
    existing_contents_lower: Set[str] = {m["content"].strip().lower() for m in existing}

    existing_lines = (
        [f"- [id={m['id']}] ({m['category']}) {m['content']}" for m in existing]
        if existing
        else ["（当前暂无长期记忆）"]
    )
    convo_lines: List[str] = []
    for idx, turn in enumerate(norm_history, start=1):
        if turn.get("question"):
            convo_lines.append(f"用户{idx}: {turn['question']}")
        if turn.get("answer"):
            convo_lines.append(f"助手{idx}: {turn['answer']}")

    messages = [
        {
            "role": "system",
            "content": (
                "你是长期记忆提取器。请分析【对话记录】，并对比【现有记忆】，"
                "仅提取值得在未来跨对话长期记住的信息：\n"
                "- fact：用户的长期个人事实、项目背景、常用实体/别名\n"
                "- preference：用户的回答风格偏好、格式偏好、关注重点\n"
                "- correction：用户明确纠错或纠正助手理解的内容\n\n"
                "严格规则：\n"
                "1. 普通的单次笔记查询、临时问答或助手从笔记里查出的普通结果，绝对不要写入记忆！\n"
                "2. 如果某条信息是对【现有记忆】中某条的修正、补充或更新，请使用 action=\"update\" 并填入对应 id。\n"
                "3. 如果没有值得长期记住的新内容，请返回 {\"actions\": []}。\n"
                "4. 仅输出合法 JSON，不要包含任何其他文字或解释。\n"
                "输出格式：{\"actions\": [{\"action\": \"add\"|\"update\", \"id\": null|数字, "
                "\"category\": \"fact\"|\"preference\"|\"correction\", \"content\": \"精炼的一句话描述\"}]}"
            ),
        },
        {
            "role": "user",
            "content": (
                "【现有记忆】\n"
                + "\n".join(existing_lines)
                + "\n\n【对话记录】\n"
                + "\n".join(convo_lines)
            ),
        },
    ]

    prefer_cloud = False
    if is_cloud_configured() and not _is_local_ollama_available():
        prefer_cloud = True

    raw_resp, engine = _call_llm_with_fallback(messages, prefer_cloud=prefer_cloud)
    payload = _parse_json_object(raw_resp)
    raw_actions = payload.get("actions")
    if not isinstance(raw_actions, list):
        return {"added": [], "updated": [], "total": len(existing), "engine": engine}

    added: List[Dict[str, Any]] = []
    updated: List[Dict[str, Any]] = []
    now_iso = _utc_now_iso()

    target_db = init_db(db_path)
    conn = _connect(target_db)
    try:
        for item in raw_actions:
            if not isinstance(item, dict):
                continue
            action = str(item.get("action") or "").strip().lower()
            content = str(item.get("content") or "").strip()
            if not content or len(content) > 500:
                continue
            category = str(item.get("category") or "fact").strip().lower()
            if category not in RAG_MEMORY_CATEGORIES:
                category = "fact"

            if action == "update":
                raw_id = item.get("id")
                try:
                    mem_id = int(raw_id) if raw_id is not None else -1
                except (TypeError, ValueError):
                    mem_id = -1
                if mem_id in existing_by_id:
                    conn.execute(
                        "UPDATE rag_memories SET category = ?, content = ?, updated_at = ? WHERE id = ?",
                        (category, content, now_iso, mem_id),
                    )
                    updated.append(
                        {"id": mem_id, "category": category, "content": content, "updated_at": now_iso}
                    )
                    existing_contents_lower.add(content.lower())
                    continue

            if action in ("add", "update"):
                if content.lower() in existing_contents_lower:
                    continue
                cur = conn.execute(
                    "INSERT INTO rag_memories (category, content, updated_at) VALUES (?, ?, ?)",
                    (category, content, now_iso),
                )
                new_id = int(cur.lastrowid) if cur.lastrowid is not None else 0
                added.append(
                    {"id": new_id, "category": category, "content": content, "updated_at": now_iso}
                )
                existing_contents_lower.add(content.lower())

        conn.commit()
    finally:
        conn.close()

    return {
        "added": added,
        "updated": updated,
        "total": len(list_memories(db_path=db_path)),
        "engine": engine,
    }


def _build_rag_prompts(
    query: str,
    sources: List[Dict[str, Any]],
    encrypted_hints: List[Dict[str, Any]],
    tag_direct: Optional[Dict[str, Any]] = None,
    history: Optional[List[Dict[str, str]]] = None,
    memories: Optional[List[Dict[str, Any]]] = None,
) -> List[Dict[str, str]]:
    system_rules = [
        "你是 HeyNote 笔记助手，请严格依据提供的【明文笔记片段】与【标签全量直查统计】回答用户问题。",
        "回答时必须注明所引用的来源笔记标题（例如《笔记标题》）。",
        "如果提供的资料中没有足够信息回答问题，请坦诚说明未在已索引的明文笔记中找到相关内容，禁止编造。",
    ]

    if memories:
        mem_lines = [f"- [{m.get('category', 'fact')}] {m.get('content', '')}" for m in memories if m.get("content")]
        if mem_lines:
            system_rules.append(
                "以下是跨对话自动记录的【用户长期记忆】（仅在相关时用于理解用户偏好、背景或纠错，"
                "引用具体笔记事实时仍以提供的笔记原文为准）：\n" + "\n".join(mem_lines)
            )

    if tag_direct:
        system_rules.append(
            f"本次问题命中标签 {'、'.join(tag_direct['matched_labels'])}。"
            f"【标签全量直查统计】已给出精确总数（共 {tag_direct['total_count']} 篇）和完整标题列表。"
            "统计数量或列举名单/人名时，必须以该全量列表为准，严禁漏数、漏项。"
        )

    if encrypted_hints:
        hint_titles = "、".join(f"《{h['title']}》" for h in encrypted_hints)
        system_rules.append(
            f"另外检测到与问题相关的加密笔记：{hint_titles}。"
            "这些加密笔记未索引正文，严禁猜测或编造其内容。"
            "请在回答末尾逐篇或统一明确提醒用户："
            "“我看到你有一篇相关的加密笔记《XXX》，因隐私保护未索引正文，建议你直接打开查阅。”"
        )

    messages: List[Dict[str, str]] = [{"role": "system", "content": "\n".join(system_rules)}]

    # v2.6.3: Attach recent 2-3 Q&A turns so follow-up questions preserve context
    for turn in (history or []):
        if turn.get("question"):
            messages.append({"role": "user", "content": turn["question"]})
        if turn.get("answer"):
            messages.append({"role": "assistant", "content": turn["answer"]})

    tag_section = ""
    if tag_direct:
        tag_section = f"【标签全量直查统计】\n{tag_direct['context_text']}\n\n"

    context_blocks: List[str] = []
    if sources:
        for i, src in enumerate(sources, start=1):
            clean_folder = _clean_folder(src.get("folder"))
            folder_label = f"（文件夹：{clean_folder}）" if clean_folder else ""
            snippet = src["content"] or "（此笔记仅有标题，无正文内容）"
            context_blocks.append(
                f"[{i}] 笔记标题：《{src['title']}》{folder_label}\n{snippet}"
            )
        context_text = "\n\n---\n\n".join(context_blocks)
    else:
        context_text = "（未检索到相关明文笔记片段）"

    encrypted_text = ""
    if encrypted_hints:
        lines = [f"- 《{h['title']}》（相关度：{h['score']}）" for h in encrypted_hints]
        encrypted_text = "\n\n【相关加密笔记标题（仅标题，无正文）】\n" + "\n".join(lines)

    user_content = (
        f"{tag_section}【明文笔记片段】\n{context_text}{encrypted_text}\n\n"
        f"【用户问题】\n{query}"
    )

    messages.append({"role": "user", "content": user_content})
    return messages


def _merge_by_rel_path(
    primary: List[Dict[str, Any]],
    secondary: List[Dict[str, Any]],
) -> List[Dict[str, Any]]:
    seen: Set[str] = set()
    merged: List[Dict[str, Any]] = []
    for item in primary + secondary:
        key = item.get("rel_path") or item.get("title") or ""
        if key in seen:
            continue
        seen.add(key)
        merged.append(item)
    return merged


def ask_notes(
    query: str,
    top_k: Optional[int] = None,
    enc_top_k: int = 3,
    enc_threshold: Optional[float] = None,
    db_path: Optional[Path] = None,
    history: Optional[List[Dict[str, Any]]] = None,
) -> Dict[str, Any]:
    """
    v2.6.4: Answer a user question using deterministic Python tag counts/listings
    (split pure count vs full list), optional multi-turn history, and local/cloud LLM
    semantic summarization with default RAG_TOP_K=10 recall.
    """
    effective_top_k = RAG_TOP_K if top_k is None else max(1, int(top_k))
    q = (query or "").strip()
    if not q:
        return {
            "answer": "请输入有效的问题。",
            "sources": [],
            "encrypted_hints": [],
            "engine": "local",
        }

    norm_history = _normalize_history(history)

    # Default siliconflow mode: route directly to cloud without probing offline local Ollama.
    # Only probe local Ollama when RAG_EMBED_PROVIDER=ollama is explicitly set.
    prefer_cloud = False
    if not _use_ollama_embedding():
        prefer_cloud = is_cloud_configured()
    elif is_cloud_configured() and not _is_local_ollama_available():
        prefer_cloud = True

    # v2.6.4+: Exact label/metadata lookup (with synonym + optional LLM fallback for count/list queries)
    tag_direct = _match_and_collect_tag_notes(q, prefer_cloud=prefer_cloud, allow_llm=True)
    is_count_or_list = bool(tag_direct) and _is_count_or_list_intent(q)
    needs_summary = _needs_semantic_summary(q)

    # Pure count/list query on a matched tag -> deterministic Python answer (zero LLM hallucination)
    if tag_direct and is_count_or_list and not needs_summary:
        return {
            "answer": _build_deterministic_tag_answer(tag_direct, query=q),
            "sources": tag_direct["sources"],
            "encrypted_hints": tag_direct["encrypted_hints"],
            "engine": "local",
            "deterministic": True,
        }

    # Lightweight Query Rewrite when multi-turn history is present (falls back to original query)
    search_query = _rewrite_query_with_history(q, norm_history, prefer_cloud=prefer_cloud) if norm_history else q
    if not tag_direct and search_query != q:
        tag_direct = _match_and_collect_tag_notes(search_query, prefer_cloud=prefer_cloud, allow_llm=False)

    search_res = search_notes(
        query=search_query,
        top_k=effective_top_k,
        enc_top_k=enc_top_k,
        enc_threshold=enc_threshold,
        db_path=db_path,
        allow_cloud_fallback=True,
        prefer_cloud=prefer_cloud,
    )
    vector_sources = search_res["results"]
    vector_enc_hints = search_res["encrypted_hints"]
    embed_engine = search_res.get("engine", "local")

    if tag_direct:
        sources = _merge_by_rel_path(tag_direct["sources"], vector_sources)
        encrypted_hints = _merge_by_rel_path(tag_direct["encrypted_hints"], vector_enc_hints)
    else:
        sources = vector_sources
        encrypted_hints = vector_enc_hints

    # Inject cross-conversation long-term memories into System Prompt
    memories = list_memories(db_path=db_path)

    # Pass vector_sources as 【明文笔记片段】 while full tag listing goes into 【标签全量直查统计】
    messages = _build_rag_prompts(
        q,
        vector_sources,
        encrypted_hints,
        tag_direct=tag_direct,
        history=norm_history,
        memories=memories,
    )
    llm_answer, engine = _call_llm_with_fallback(
        messages,
        prefer_cloud=(prefer_cloud or embed_engine == "cloud"),
    )

    if tag_direct and is_count_or_list:
        answer = _build_deterministic_tag_answer(tag_direct, query=q) + "\n\n---\n\n" + llm_answer
    else:
        answer = llm_answer

    result: Dict[str, Any] = {
        "answer": answer,
        "sources": sources,
        "encrypted_hints": encrypted_hints,
        "engine": engine,
    }
    if search_query != q:
        result["rewritten_query"] = search_query
    return result


# Version: v2.6.4 - HeyNote RAG Service (Split Count vs List + Default Top-K 10)
