# Version: V2.3.0-heynote
import hashlib
import hmac
import logging
import os
import re
import secrets
import shutil
import threading
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

from fastapi import BackgroundTasks, Depends, FastAPI, File, Form, HTTPException, Request, Response, UploadFile
from fastapi.responses import FileResponse, HTMLResponse
from pydantic import BaseModel, Field

logger = logging.getLogger("heynote.web")

# ---------------------------------------------------------------------------
# Configuration
# ---------------------------------------------------------------------------

APP_VERSION = "2.3.0-heynote"
WEB_VERSION = "2.6.7"
NOTES_DATA_DIR = Path(os.environ.get("NOTES_DATA_DIR", "/data")).resolve()
NOTES_MD_DIR = NOTES_DATA_DIR / "notes-md"
NOTES_ASSETS_DIR = NOTES_DATA_DIR / "notes-assets"
WEB_BACKUPS_DIR = NOTES_DATA_DIR / ".web-backups"

WEB_PASSWORD = os.environ.get("WEB_PASSWORD", "").strip()
SESSION_COOKIE_NAME = "heynote_session"
SESSION_SECRET = hashlib.sha256(
    (WEB_PASSWORD or "heynote-local-dev-secret").encode("utf-8") + b":heynote-web-v2.2"
).digest()
MAX_BACKUPS = 20
MAX_FILENAME_LENGTH = 200
MAX_UPLOAD_BYTES = 25 * 1024 * 1024  # 25 MB

ALLOWED_IMAGE_EXTS = {".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp", ".svg", ".avif"}

FRONTEND_DIR = Path(__file__).resolve().parent.parent / "frontend"

# Standard 15 YAML frontmatter keys in Note.kt order
STANDARD_YAML_KEYS = [
    "id",
    "created",
    "updated",
    "modified",
    "device",
    "type",
    "sort",
    "imported",
    "labels",
    "color",
    "pinned",
    "folder",
    "archived",
    "favorite",
    "private",
]
STANDARD_KEY_SET = set(STANDARD_YAML_KEYS) | {"isFavorite", "isPrivate", "tags", "deleted", "deleted_at"}

app = FastAPI(title="HeyNote Web Editor", version=APP_VERSION)


# ---------------------------------------------------------------------------
# Authentication helpers
# ---------------------------------------------------------------------------

def _make_session_token() -> str:
    nonce = secrets.token_hex(16)
    ts = str(int(time.time()))
    payload = f"{nonce}.{ts}".encode("utf-8")
    sig = hmac.new(SESSION_SECRET, payload, hashlib.sha256).hexdigest()
    return f"{nonce}.{ts}.{sig}"


def _verify_session_token(token: Optional[str]) -> bool:
    if not WEB_PASSWORD:
        return True
    if not token:
        return False
    parts = token.split(".")
    if len(parts) != 3:
        return False
    nonce, ts, sig = parts
    payload = f"{nonce}.{ts}".encode("utf-8")
    expected = hmac.new(SESSION_SECRET, payload, hashlib.sha256).hexdigest()
    return hmac.compare_digest(sig, expected)


def require_auth(request: Request) -> None:
    if not WEB_PASSWORD:
        return
    token = request.cookies.get(SESSION_COOKIE_NAME)
    if not _verify_session_token(token):
        raise HTTPException(status_code=401, detail="未登录或登录已过期")


def _raise_fs_error(action: str, target: Path, exc: Exception) -> None:
    status = 403 if isinstance(exc, PermissionError) else 500
    err_type = type(exc).__name__
    raise HTTPException(
        status_code=status,
        detail=f"{action}失败（{err_type}）: {exc} | 目标路径: {target}",
    )


# ---------------------------------------------------------------------------
# YAML Frontmatter & Markdown Parser / Serializer (100% aligned with Note.kt)
# ---------------------------------------------------------------------------

FRONTMATTER_RE = re.compile(r"\A---\n(.*?)\n---\n?(.*)\Z", re.DOTALL)
MULTILINE_LIST_ITEM_RE = re.compile(r"^\s*-\s+(.*)$")
ENC_V1_PREFIX = "ENC_V1:"
ENC_V2_PREFIX = "ENC_V2:"
CHECKLIST_LINE_RE = re.compile(r"^([ \t]*)[-*+]\s+\[([ xX]?)\](?:\s+(.*))?$")


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def unquote_yaml(raw: str) -> str:
    t = raw.strip()
    if len(t) >= 2 and t.startswith('"') and t.endswith('"'):
        return t[1:-1].replace('\\"', '"')
    if len(t) >= 2 and t.startswith("'") and t.endswith("'"):
        return t[1:-1].replace("''", "'")
    return t


def parse_inline_yaml_list(raw_scalar: str) -> List[str]:
    trimmed = raw_scalar.strip()
    if not trimmed or trimmed == "[]":
        return []
    inner = trimmed[1:-1].strip() if (trimmed.startswith("[") and trimmed.endswith("]")) else trimmed
    if not inner:
        return []
    result: List[str] = []
    current: List[str] = []
    quote_char: Optional[str] = None
    i = 0
    while i < len(inner):
        c = inner[i]
        if quote_char is not None:
            if c == "\\" and i + 1 < len(inner):
                current.append(inner[i + 1])
                i += 2
                continue
            if c == quote_char:
                quote_char = None
            else:
                current.append(c)
        elif c in ('"', "'"):
            quote_char = c
        elif c == ",":
            item = "".join(current).strip()
            if item:
                result.append(item)
            current = []
        else:
            current.append(c)
        i += 1
    tail = "".join(current).strip()
    if tail:
        result.append(tail)
    seen = set()
    deduped = []
    for x in result:
        if x not in seen:
            seen.add(x)
            deduped.append(x)
    return deduped


def parse_yaml_bool(raw: Optional[str]) -> Optional[bool]:
    if raw is None:
        return None
    v = unquote_yaml(raw).lower()
    if v == "true":
        return True
    if v == "false":
        return False
    return None


def parse_yaml_int(raw: Optional[str]) -> Optional[int]:
    if raw is None:
        return None
    v = unquote_yaml(raw)
    try:
        return int(v)
    except ValueError:
        return None


def parse_iso_to_ms(raw: Optional[str]) -> Optional[int]:
    if not raw:
        return None
    v = unquote_yaml(raw).strip()
    if not v:
        return None
    try:
        if v.endswith("Z"):
            v = v[:-1] + "+00:00"
        dt = datetime.fromisoformat(v)
        if dt.tzinfo is None:
            dt = dt.replace(tzinfo=timezone.utc)
        return int(dt.timestamp() * 1000)
    except Exception:
        return None


def parse_frontmatter_raw(yaml_block: str) -> Tuple[Dict[str, str], Dict[str, List[str]], List[Tuple[str, List[str]]]]:
    """
    Parse YAML frontmatter preserving scalar values, block lists, and unknown/custom raw blocks.
    """
    scalars: Dict[str, str] = {}
    lists: Dict[str, List[str]] = {}
    extra_entries: List[Tuple[str, List[str]]] = []

    current_list_key: Optional[str] = None
    current_extra_key: Optional[str] = None

    for raw_line in yaml_block.splitlines():
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            if current_extra_key is not None and extra_entries:
                extra_entries[-1][1].append(raw_line)
            continue

        if current_list_key is not None and MULTILINE_LIST_ITEM_RE.match(raw_line):
            m = MULTILINE_LIST_ITEM_RE.match(raw_line)
            assert m is not None
            item = unquote_yaml(m.group(1))
            if item:
                lists.setdefault(current_list_key, []).append(item)
            if current_extra_key == current_list_key and extra_entries:
                extra_entries[-1][1].append(raw_line)
            continue

        if raw_line.startswith(" ") or raw_line.startswith("\t"):
            if current_extra_key is not None and extra_entries:
                extra_entries[-1][1].append(raw_line)
            continue

        colon_idx = raw_line.find(":")
        if colon_idx > 0:
            key = raw_line[:colon_idx].strip()
            value = raw_line[colon_idx + 1:].strip()
            if value == "":
                current_list_key = key
                scalars[key] = ""
            else:
                current_list_key = None
                scalars[key] = value

            if key not in STANDARD_KEY_SET:
                current_extra_key = key
                extra_entries.append((key, [raw_line]))
            else:
                current_extra_key = None
        else:
            current_list_key = None
            current_extra_key = None

    return scalars, lists, extra_entries


def contains_prefix_payload(body: str, prefix: str) -> bool:
    if not body:
        return False
    if body.lstrip().startswith(prefix):
        return True
    for line in body.splitlines():
        s = line.strip()
        if s.startswith(prefix):
            return True
        m = CHECKLIST_LINE_RE.match(line)
        if m and (m.group(3) or "").strip().startswith(prefix):
            return True
    return False


def contains_v1_payload(body: str) -> bool:
    return contains_prefix_payload(body, ENC_V1_PREFIX)


def contains_v2_payload(body: str) -> bool:
    return contains_prefix_payload(body, ENC_V2_PREFIX)


def validate_v2_private_body(body: str, note_type: str) -> Tuple[bool, str]:
    """
    Strict security check for saving private notes (V2.2.0-heynote):
    - Text note: empty body is allowed; otherwise stripped body must be a single ENC_V2: payload.
    - Checklist note: every non-empty checklist item text must start with ENC_V2:.
    Never allow plaintext persistence for private: true notes!
    """
    if not body or not body.strip():
        return True, ""

    if contains_v1_payload(body):
        return False, "禁止在网页端写入旧版 ENC_V1 硬件加密块"

    if note_type == "checklist":
        for raw_line in body.splitlines():
            if not raw_line.strip():
                continue
            m = CHECKLIST_LINE_RE.match(raw_line)
            if not m:
                return False, "私密清单笔记包含未加密的非法行，拒绝明文落盘"
            item_text = (m.group(3) or "").strip()
            if item_text and not item_text.startswith(ENC_V2_PREFIX):
                return False, "私密清单笔记的所有非空项必须以 ENC_V2: 加密，拒绝明文落盘"
        return True, ""

    stripped = body.strip()
    if not stripped.startswith(ENC_V2_PREFIX) or "\n" in stripped:
        return False, "私密文本笔记正文必须以单行 ENC_V2: 密文提交，拒绝明文落盘"
    if len(stripped) <= len(ENC_V2_PREFIX) + 16:
        return False, "ENC_V2 密文长度异常，拒绝写入"
    return True, ""


def detect_encryption_version(is_private: bool, body: str) -> str:
    if contains_v1_payload(body):
        return "v1"
    if contains_v2_payload(body):
        return "v2"
    if is_private:
        return "v2" if not body.strip() else "v1"
    return "none"


def parse_markdown_file(file_path: Path, rel_folder: Optional[str]) -> Dict[str, Any]:
    raw_text = file_path.read_text(encoding="utf-8", errors="replace")
    normalized = raw_text.lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n")

    stat = file_path.stat()
    file_mtime_ms = int(stat.st_mtime * 1000)

    scalars: Dict[str, str] = {}
    lists: Dict[str, List[str]] = {}
    extra_entries: List[Tuple[str, List[str]]] = []
    content_block = normalized

    m = FRONTMATTER_RE.match(normalized)
    if m:
        yaml_block = m.group(1)
        content_block = m.group(2)
        scalars, lists, extra_entries = parse_frontmatter_raw(yaml_block)

    lines = content_block.split("\n")
    title_line_idx = -1
    title = ""
    for idx, ln in enumerate(lines):
        if ln.startswith("# "):
            title_line_idx = idx
            title = ln[2:].strip()
            break

    if title_line_idx >= 0:
        rest = lines[title_line_idx + 1:]
        while rest and rest[0].strip() == "":
            rest.pop(0)
        body = "\n".join(rest).rstrip("\n")
    else:
        yaml_title = unquote_yaml(scalars.get("title", "")) if "title" in scalars else ""
        title = yaml_title or file_path.stem
        body = content_block.strip()

    if not title:
        title = file_path.stem or "Untitled"

    note_id = unquote_yaml(scalars.get("id", "")) or str(uuid.uuid5(uuid.NAMESPACE_URL, str(file_path)))
    created_str = unquote_yaml(scalars.get("created", ""))
    modified_str = unquote_yaml(scalars.get("modified", "")) or unquote_yaml(scalars.get("updated", ""))
    updated_str = unquote_yaml(scalars.get("updated", "")) or modified_str

    modified_ms = parse_iso_to_ms(modified_str) or parse_iso_to_ms(created_str) or file_mtime_ms
    created_ms = parse_iso_to_ms(created_str) or modified_ms

    if not created_str:
        created_str = datetime.fromtimestamp(created_ms / 1000, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    if not modified_str:
        modified_str = datetime.fromtimestamp(modified_ms / 1000, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    if not updated_str:
        updated_str = modified_str

    device = unquote_yaml(scalars.get("device", "")) or ""
    note_type = unquote_yaml(scalars.get("type", "text")).lower() or "text"
    if note_type not in ("text", "checklist"):
        note_type = "text"

    sort_opt = unquote_yaml(scalars.get("sort", "")) or None
    imported_at = parse_yaml_int(scalars.get("imported"))

    labels: List[str] = []
    if lists.get("labels"):
        labels = list(dict.fromkeys(x.strip() for x in lists["labels"] if x.strip()))
    elif lists.get("tags"):
        labels = list(dict.fromkeys(x.strip() for x in lists["tags"] if x.strip()))
    elif scalars.get("labels"):
        labels = parse_inline_yaml_list(scalars["labels"])
    elif scalars.get("tags"):
        labels = parse_inline_yaml_list(scalars["tags"])

    color = unquote_yaml(scalars.get("color", "")) or None
    pinned = parse_yaml_bool(scalars.get("pinned"))
    raw_yaml_folder = unquote_yaml(scalars.get("folder", "")).strip()
    if raw_yaml_folder.lower() in ("", "null", "none", "~"):
        raw_yaml_folder = ""
    folder = rel_folder if rel_folder else (raw_yaml_folder or None)
    archived = parse_yaml_int(scalars.get("archived"))

    fav_raw = scalars.get("favorite") if "favorite" in scalars else scalars.get("isFavorite")
    favorite = parse_yaml_bool(fav_raw) is True

    priv_raw = scalars.get("private") if "private" in scalars else scalars.get("isPrivate")
    is_private = parse_yaml_bool(priv_raw) is True

    is_deleted = parse_yaml_bool(scalars.get("deleted")) is True
    deleted_at = unquote_yaml(scalars.get("deleted_at", "")) or None

    enc_ver = detect_encryption_version(is_private, body)
    is_private_effective = is_private or enc_ver in ("v1", "v2")
    # Only legacy V1 (Android Keystore hardware-locked) is permanently locked on Web
    is_locked = enc_ver == "v1"

    rel_path = file_path.relative_to(NOTES_MD_DIR).as_posix()

    return {
        "id": note_id,
        "rel_path": rel_path,
        "title": title,
        "body": "" if is_locked else body,
        "created": created_str,
        "updated": updated_str,
        "modified": modified_str,
        "created_ms": created_ms,
        "modified_ms": modified_ms,
        "device": device,
        "type": note_type,
        "sort": sort_opt,
        "imported": imported_at,
        "labels": labels,
        "color": color,
        "pinned": pinned,
        "folder": folder,
        "archived": archived,
        "favorite": favorite,
        "private": is_private_effective,
        "deleted": is_deleted,
        "deleted_at": deleted_at,
        "encryption_version": enc_ver,
        "is_locked": is_locked,
        "extra_yaml": extra_entries,
    }


def _format_yaml_label(label: str) -> str:
    if any(ch in label for ch in (",", ":", '"', "[", "]")):
        escaped = label.replace('"', '\\"')
        return f'"{escaped}"'
    return label


def serialize_markdown(meta: Dict[str, Any], title: str, body: str) -> str:
    """
    Serialize note to Markdown with YAML frontmatter 100% aligned with Note.kt toMarkdown().
    Preserves all 15 standard fields and any custom/unknown YAML keys.
    """
    note_id = meta["id"]
    created = meta["created"]
    updated = meta["updated"]
    modified = meta["modified"]
    device = meta.get("device") or "desktop"
    note_type = meta.get("type") or "text"

    yaml_lines = [
        "---",
        f"id: {note_id}",
        f"created: {created}",
        f"updated: {updated}",
        f"modified: {modified}",
        f"device: {device}",
        f"type: {note_type}",
    ]

    if note_type == "checklist" and meta.get("sort"):
        yaml_lines.append(f"sort: {meta['sort']}")
    if meta.get("imported") is not None:
        yaml_lines.append(f"imported: {meta['imported']}")

    labels = [x.strip() for x in (meta.get("labels") or []) if x and x.strip()]
    if labels:
        formatted = ", ".join(_format_yaml_label(x) for x in dict.fromkeys(labels))
        yaml_lines.append(f"labels: [{formatted}]")

    if meta.get("color"):
        yaml_lines.append(f'color: "{meta["color"]}"')
    if meta.get("pinned") is not None:
        yaml_lines.append(f"pinned: {'true' if meta['pinned'] else 'false'}")
    if meta.get("folder"):
        yaml_lines.append(f'folder: "{meta["folder"]}"')
    if meta.get("archived") is not None:
        yaml_lines.append(f"archived: {meta['archived']}")
    if meta.get("favorite"):
        yaml_lines.append("favorite: true")
    if meta.get("private"):
        yaml_lines.append("private: true")
    if meta.get("deleted"):
        yaml_lines.append("deleted: true")
        if meta.get("deleted_at"):
            yaml_lines.append(f"deleted_at: {meta['deleted_at']}")

    for _, raw_lines in (meta.get("extra_yaml") or []):
        for ln in raw_lines:
            yaml_lines.append(ln)

    yaml_lines.append("---")

    clean_title = (title or "Untitled").replace("\n", " ").strip() or "Untitled"
    folder = meta.get("folder")
    if meta.get("private"):
        normalized_body = body.replace("\r\n", "\n").replace("\r", "\n")
    else:
        normalized_body = rewrite_asset_paths_for_folder(
            body.replace("\r\n", "\n").replace("\r", "\n"), folder
        )

    header = "\n".join(yaml_lines) + f"\n\n# {clean_title}"
    if normalized_body.strip():
        return header + "\n\n" + normalized_body.rstrip("\n") + "\n"
    return header + "\n"


def rewrite_asset_paths_for_folder(body: str, folder: Optional[str]) -> str:
    prefix = "../../notes-assets/" if folder else "../notes-assets/"
    body = re.sub(r"\]\(/api/assets/([^)\s]+)\)", rf"]({prefix}\1)", body)
    body = re.sub(r'src=(["\'])/api/assets/([^"\']+)\1', rf'src=\1{prefix}\2\1', body, flags=re.IGNORECASE)
    body = re.sub(r"\]\((?:\.\./)+notes-assets/([^)\s]+)\)", rf"]({prefix}\1)", body)
    body = re.sub(r"\]\(\.assets/([^)\s]+)\)", rf"]({prefix}\1)", body)
    body = re.sub(r'src=(["\'])(?:\.\./)+notes-assets/([^"\']+)\1', rf'src=\1{prefix}\2\1', body, flags=re.IGNORECASE)
    return body


def sanitize_filename(title: str) -> str:
    s = re.sub(r'[<>:"/\\|?*]', "_", title or "")
    s = re.sub(r"\s+", " ", s)
    s = s[:MAX_FILENAME_LENGTH].strip("_ ")
    return s or "Untitled"


def sanitize_folder_name(folder: Optional[str]) -> Optional[str]:
    if not folder:
        return None
    clean = re.sub(r'[<>:"/\\|?*]', "_", folder.strip()).strip(". ")
    if not clean or clean in (".", ".."):
        return None
    return clean


def ensure_dirs(write_required: bool = False) -> None:
    for d in (NOTES_MD_DIR, NOTES_ASSETS_DIR, WEB_BACKUPS_DIR):
        try:
            d.mkdir(parents=True, exist_ok=True)
        except (PermissionError, OSError) as exc:
            if write_required:
                _raise_fs_error("创建数据目录", d, exc)


def backup_file_before_write(file_path: Path) -> None:
    """Copy original .md to /data/.web-backups/ using content-only copyfile (NAS ACL safe) and keep latest 20."""
    if not file_path.exists():
        return
    try:
        WEB_BACKUPS_DIR.mkdir(parents=True, exist_ok=True)
        ts = datetime.now(timezone.utc).strftime("%Y%m%d_%H%M%S_%f")
        safe_stem = re.sub(r"[^A-Za-z0-9._\-\u4e00-\u9fff]+", "_", file_path.stem)[:60]
        backup_dest = WEB_BACKUPS_DIR / f"{ts}_{safe_stem}.md"
        shutil.copyfile(file_path, backup_dest)
    except (PermissionError, OSError) as exc:
        _raise_fs_error("保存前自动备份", WEB_BACKUPS_DIR, exc)

    try:
        backups = sorted(
            (p for p in WEB_BACKUPS_DIR.iterdir() if p.is_file() and p.suffix == ".md"),
            key=lambda p: p.stat().st_mtime,
            reverse=True,
        )
        for old in backups[MAX_BACKUPS:]:
            try:
                old.unlink()
            except OSError:
                pass
    except OSError:
        pass


# ---------------------------------------------------------------------------
# Scanning & Lookup Helpers
# ---------------------------------------------------------------------------

def iter_md_files() -> List[Tuple[Path, Optional[str]]]:
    ensure_dirs(write_required=False)
    if not NOTES_MD_DIR.exists():
        return []
    results: List[Tuple[Path, Optional[str]]] = []
    for p in sorted(NOTES_MD_DIR.iterdir()):
        if p.is_file() and p.suffix.lower() == ".md" and not p.name.startswith("."):
            results.append((p, None))
        elif p.is_dir() and not p.name.startswith("."):
            folder_name = p.name
            try:
                for sub in sorted(p.iterdir()):
                    if sub.is_file() and sub.suffix.lower() == ".md" and not sub.name.startswith("."):
                        results.append((sub, folder_name))
            except OSError:
                continue
    return results


def list_folders_on_disk() -> List[str]:
    ensure_dirs(write_required=False)
    if not NOTES_MD_DIR.exists():
        return []
    folders = []
    for p in sorted(NOTES_MD_DIR.iterdir()):
        if p.is_dir() and not p.name.startswith("."):
            folders.append(p.name)
    return folders


def find_note_by_id(note_id: str) -> Optional[Tuple[Path, Dict[str, Any]]]:
    for path, folder in iter_md_files():
        try:
            parsed = parse_markdown_file(path, folder)
            if parsed["id"] == note_id:
                return path, parsed
        except Exception:
            continue
    return None


def resolve_target_path(title: str, note_id: str, folder: Optional[str], current_path: Optional[Path] = None) -> Path:
    ensure_dirs(write_required=True)
    target_dir = NOTES_MD_DIR / folder if folder else NOTES_MD_DIR
    try:
        target_dir.mkdir(parents=True, exist_ok=True)
    except (PermissionError, OSError) as exc:
        _raise_fs_error("创建笔记目录", target_dir, exc)

    base = sanitize_filename(title)
    candidate = target_dir / f"{base}.md"

    if current_path is not None and candidate.resolve() == current_path.resolve():
        return candidate

    if not candidate.exists():
        return candidate

    try:
        existing = parse_markdown_file(candidate, folder)
        if existing["id"] == note_id:
            return candidate
    except Exception:
        pass

    short_id = note_id[:8]
    return target_dir / f"{base}_{short_id}.md"


def make_snippet(body: str, is_private: bool, enc_ver: str) -> str:
    if enc_ver == "v1":
        return "🔒 旧版手机硬件加密（ENC_V1），请使用手机端查看或升级"
    if is_private or enc_ver == "v2":
        return "🔒 跨端加密私密笔记（ENC_V2），点击输入主密码解锁查看"
    text = re.sub(r"<[^>]+>", " ", body or "")
    text = re.sub(r"!\[[^\]]*\]\([^)]+\)", "[图片]", text)
    text = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", text)
    text = re.sub(r"[#*`~=>_\-]+", " ", text)
    text = re.sub(r"\s+", " ", text).strip()
    return text[:140]


def to_summary(note: Dict[str, Any]) -> Dict[str, Any]:
    return {
        "id": note["id"],
        "rel_path": note["rel_path"],
        "title": note["title"],
        "snippet": make_snippet(note["body"], note["private"], note["encryption_version"]),
        "created": note["created"],
        "updated": note["updated"],
        "modified": note["modified"],
        "created_ms": note["created_ms"],
        "modified_ms": note["modified_ms"],
        "device": note["device"],
        "type": note["type"],
        "labels": note["labels"],
        "color": note["color"],
        "pinned": bool(note["pinned"]),
        "folder": note["folder"],
        "archived": note["archived"],
        "favorite": bool(note["favorite"]),
        "private": bool(note["private"]),
        "encryption_version": note["encryption_version"],
        "is_locked": bool(note["is_locked"]),
    }


def to_detail(note: Dict[str, Any]) -> Dict[str, Any]:
    out = to_summary(note)
    out.update({
        "body": note["body"],
        "sort": note["sort"],
        "imported": note["imported"],
    })
    return out


# ---------------------------------------------------------------------------
# Pydantic Schemas
# ---------------------------------------------------------------------------

class LoginRequest(BaseModel):
    password: str


class NoteCreateRequest(BaseModel):
    title: str = "未命名笔记"
    body: str = ""
    folder: Optional[str] = None
    labels: List[str] = Field(default_factory=list)
    type: str = "text"
    pinned: Optional[bool] = None
    favorite: bool = False
    private: bool = False
    color: Optional[str] = None


class NoteUpdateRequest(BaseModel):
    title: Optional[str] = None
    body: Optional[str] = None
    folder: Optional[str] = None
    folder_set: bool = False
    labels: Optional[List[str]] = None
    pinned: Optional[bool] = None
    pinned_set: bool = False
    favorite: Optional[bool] = None
    private: Optional[bool] = None
    archived: Optional[int] = None
    archived_set: bool = False
    color: Optional[str] = None
    color_set: bool = False
    type: Optional[str] = None


class FolderCreateRequest(BaseModel):
    name: str


# ---------------------------------------------------------------------------
# Auth Endpoints
# ---------------------------------------------------------------------------

@app.get("/api/auth/status")
def auth_status(request: Request):
    if not WEB_PASSWORD:
        return {"auth_required": False, "authenticated": True}
    token = request.cookies.get(SESSION_COOKIE_NAME)
    return {"auth_required": True, "authenticated": _verify_session_token(token)}


@app.post("/api/auth/login")
def auth_login(payload: LoginRequest, response: Response):
    if not WEB_PASSWORD:
        return {"ok": True}
    if not hmac.compare_digest(payload.password, WEB_PASSWORD):
        raise HTTPException(status_code=401, detail="密码错误")
    token = _make_session_token()
    # Session cookie (no max_age): cleared when the browser session ends
    response.set_cookie(
        key=SESSION_COOKIE_NAME,
        value=token,
        httponly=True,
        samesite="lax",
    )
    return {"ok": True}


@app.post("/api/auth/logout")
def auth_logout(response: Response):
    response.delete_cookie(SESSION_COOKIE_NAME)
    return {"ok": True}


# ---------------------------------------------------------------------------
# Notes API Endpoints
# ---------------------------------------------------------------------------

@app.get("/api/notes", dependencies=[Depends(require_auth)])
def list_notes(
    q: Optional[str] = None,
    folder: Optional[str] = None,
    label: Optional[str] = None,
    filter: Optional[str] = None,  # all | favorite | pinned | private | archived
):
    all_notes: List[Dict[str, Any]] = []
    label_counts: Dict[str, int] = {}
    folder_counts: Dict[str, int] = {f: 0 for f in list_folders_on_disk()}

    counts = {
        "all": 0,
        "favorite": 0,
        "pinned": 0,
        "private": 0,
        "archived": 0,
    }

    for path, rel_folder in iter_md_files():
        try:
            note = parse_markdown_file(path, rel_folder)
        except Exception:
            continue
        if note.get("deleted"):
            continue
        all_notes.append(note)

        is_arch = note["archived"] is not None
        if is_arch:
            counts["archived"] += 1
        else:
            counts["all"] += 1
            if note["favorite"]:
                counts["favorite"] += 1
            if note["pinned"]:
                counts["pinned"] += 1
            if note["private"]:
                counts["private"] += 1
            if note["folder"]:
                folder_counts[note["folder"]] = folder_counts.get(note["folder"], 0) + 1
            for lb in note["labels"]:
                label_counts[lb] = label_counts.get(lb, 0) + 1

    filtered: List[Dict[str, Any]] = []
    query_lower = q.strip().lower() if q else ""

    for n in all_notes:
        is_arch = n["archived"] is not None
        if filter == "archived":
            if not is_arch:
                continue
        else:
            if is_arch:
                continue
            if filter == "favorite" and not n["favorite"]:
                continue
            if filter == "pinned" and not n["pinned"]:
                continue
            if filter == "private" and not n["private"]:
                continue

        if folder is not None:
            if folder == "__root__":
                if n["folder"] is not None:
                    continue
            elif n["folder"] != folder:
                continue

        if label and label not in n["labels"]:
            continue

        if query_lower:
            haystack = " ".join([
                n["title"] or "",
                "" if n["private"] else (n["body"] or ""),
                " ".join(n["labels"]),
                n["folder"] or "",
            ]).lower()
            if query_lower not in haystack:
                continue

        filtered.append(n)

    filtered.sort(key=lambda x: (1 if x["pinned"] else 0, x["modified_ms"]), reverse=True)

    return {
        "notes": [to_summary(n) for n in filtered],
        "counts": counts,
        "folders": [{"name": k, "count": v} for k, v in sorted(folder_counts.items())],
        "labels": [{"name": k, "count": v} for k, v in sorted(label_counts.items(), key=lambda kv: (-kv[1], kv[0]))],
    }


@app.get("/api/notes/{note_id}", dependencies=[Depends(require_auth)])
def get_note(note_id: str):
    found = find_note_by_id(note_id)
    if not found:
        raise HTTPException(status_code=404, detail="笔记不存在")
    _, note = found
    return to_detail(note)


@app.post("/api/notes", dependencies=[Depends(require_auth)])
def create_note(payload: NoteCreateRequest, background_tasks: BackgroundTasks):
    if payload.body and contains_v1_payload(payload.body):
        raise HTTPException(status_code=403, detail="禁止在网页端创建包含旧版 ENC_V1 硬件加密块的笔记")

    note_type = payload.type if payload.type in ("text", "checklist") else "text"
    if payload.private:
        ok, err_msg = validate_v2_private_body(payload.body, note_type)
        if not ok:
            raise HTTPException(status_code=400, detail=err_msg)

    now_iso = utc_now_iso()
    note_id = str(uuid.uuid4())
    folder = sanitize_folder_name(payload.folder)

    meta: Dict[str, Any] = {
        "id": note_id,
        "created": now_iso,
        "updated": now_iso,
        "modified": now_iso,
        "device": "desktop",
        "type": note_type,
        "sort": None,
        "imported": None,
        "labels": [x.strip() for x in payload.labels if x.strip()],
        "color": payload.color,
        "pinned": payload.pinned,
        "folder": folder,
        "archived": None,
        "favorite": bool(payload.favorite),
        "private": bool(payload.private),
        "extra_yaml": [],
    }

    target_path = resolve_target_path(payload.title, note_id, folder)
    md_text = serialize_markdown(meta, payload.title, payload.body)
    try:
        with open(target_path, "w", encoding="utf-8", newline="\n") as f:
            f.write(md_text)
    except (PermissionError, OSError) as exc:
        _raise_fs_error("新建笔记写入", target_path, exc)

    parsed = parse_markdown_file(target_path, folder)
    background_tasks.add_task(_run_rag_index_background, "create")
    return to_detail(parsed)


@app.put("/api/notes/{note_id}", dependencies=[Depends(require_auth)])
def update_note(note_id: str, payload: NoteUpdateRequest, background_tasks: BackgroundTasks):
    found = find_note_by_id(note_id)
    if not found:
        raise HTTPException(status_code=404, detail="笔记不存在")

    old_path, existing = found

    # Legacy V1 (Android Keystore) notes remain strictly read-only on Web
    if existing["is_locked"] or existing["encryption_version"] == "v1":
        raise HTTPException(
            status_code=403,
            detail="此笔记为旧版手机硬件加密（ENC_V1），无法在网页端解密或修改",
        )

    new_type = payload.type if payload.type in ("text", "checklist") else existing["type"]
    new_private = payload.private if payload.private is not None else existing["private"]
    new_body = payload.body if payload.body is not None else existing["body"]

    if new_body and contains_v1_payload(new_body):
        raise HTTPException(status_code=403, detail="禁止写入旧版 ENC_V1 硬件加密块")

    if new_private:
        ok, err_msg = validate_v2_private_body(new_body, new_type)
        if not ok:
            raise HTTPException(status_code=400, detail=err_msg)

    now_iso = utc_now_iso()
    new_title = payload.title if payload.title is not None else existing["title"]
    new_folder = sanitize_folder_name(payload.folder) if payload.folder_set else existing["folder"]
    new_labels = [x.strip() for x in payload.labels if x.strip()] if payload.labels is not None else existing["labels"]
    new_pinned = payload.pinned if payload.pinned_set else existing["pinned"]
    new_favorite = payload.favorite if payload.favorite is not None else existing["favorite"]
    new_archived = payload.archived if payload.archived_set else existing["archived"]
    new_color = payload.color if payload.color_set else existing["color"]

    meta: Dict[str, Any] = {
        "id": existing["id"],
        "created": existing["created"],
        "updated": now_iso,
        "modified": now_iso,
        "device": "desktop",
        "type": new_type,
        "sort": existing["sort"],
        "imported": existing["imported"],
        "labels": new_labels,
        "color": new_color,
        "pinned": new_pinned,
        "folder": new_folder,
        "archived": new_archived,
        "favorite": bool(new_favorite),
        "private": bool(new_private),
        "deleted": False,
        "deleted_at": None,
        "extra_yaml": existing["extra_yaml"],
    }

    backup_file_before_write(old_path)

    target_path = resolve_target_path(new_title, existing["id"], new_folder, current_path=old_path)
    md_text = serialize_markdown(meta, new_title, new_body)
    try:
        with open(target_path, "w", encoding="utf-8", newline="\n") as f:
            f.write(md_text)
    except (PermissionError, OSError) as exc:
        _raise_fs_error("保存笔记写入", target_path, exc)

    if target_path.resolve() != old_path.resolve() and old_path.exists():
        try:
            old_path.unlink()
        except (PermissionError, OSError) as exc:
            _raise_fs_error("重命名/移动后清理旧文件", old_path, exc)

    parsed = parse_markdown_file(target_path, new_folder)
    background_tasks.add_task(_run_rag_index_background, "update")
    return to_detail(parsed)


@app.delete("/api/notes/{note_id}", dependencies=[Depends(require_auth)])
def delete_note(note_id: str, background_tasks: BackgroundTasks):
    found = find_note_by_id(note_id)
    if not found:
        raise HTTPException(status_code=404, detail="笔记不存在")

    old_path, existing = found
    if existing["is_locked"] or existing["encryption_version"] == "v1":
        raise HTTPException(
            status_code=403,
            detail="此笔记为旧版手机硬件加密（ENC_V1），无法在网页端删除",
        )

    backup_file_before_write(old_path)
    now_iso = utc_now_iso()
    meta: Dict[str, Any] = {
        "id": existing["id"],
        "created": existing["created"],
        "updated": now_iso,
        "modified": now_iso,
        "device": "desktop",
        "type": existing["type"],
        "sort": existing["sort"],
        "imported": existing["imported"],
        "labels": existing["labels"],
        "color": existing["color"],
        "pinned": existing["pinned"],
        "folder": existing["folder"],
        "archived": existing["archived"],
        "favorite": bool(existing["favorite"]),
        "private": bool(existing["private"]),
        "deleted": True,
        "deleted_at": now_iso,
        "extra_yaml": existing["extra_yaml"],
    }
    md_text = serialize_markdown(meta, existing["title"], existing["body"])
    try:
        with open(old_path, "w", encoding="utf-8", newline="\n") as f:
            f.write(md_text)
    except (PermissionError, OSError) as exc:
        _raise_fs_error("软删除笔记写入", old_path, exc)
    background_tasks.add_task(_run_rag_index_background, "delete")
    return {"ok": True, "id": note_id, "deleted": True, "deleted_at": now_iso}


# ---------------------------------------------------------------------------
# Folder & Asset Endpoints
# ---------------------------------------------------------------------------

@app.post("/api/folders", dependencies=[Depends(require_auth)])
def create_folder(payload: FolderCreateRequest):
    clean = sanitize_folder_name(payload.name)
    if not clean:
        raise HTTPException(status_code=400, detail="文件夹名称无效")
    ensure_dirs(write_required=True)
    target = NOTES_MD_DIR / clean
    try:
        target.mkdir(parents=True, exist_ok=True)
    except (PermissionError, OSError) as exc:
        _raise_fs_error("新建文件夹", target, exc)
    return {"ok": True, "name": clean}


@app.post("/api/assets", dependencies=[Depends(require_auth)])
async def upload_asset(
    file: UploadFile = File(...),
    folder: Optional[str] = Form(default=None),
):
    ensure_dirs(write_required=True)
    orig_name = file.filename or "image.png"
    ext = Path(orig_name).suffix.lower()
    if ext not in ALLOWED_IMAGE_EXTS:
        ct = (file.content_type or "").lower()
        ct_map = {
            "image/png": ".png",
            "image/jpeg": ".jpg",
            "image/gif": ".gif",
            "image/webp": ".webp",
            "image/bmp": ".bmp",
            "image/svg+xml": ".svg",
        }
        ext = ct_map.get(ct, ".png")

    data = await file.read()
    if not data:
        raise HTTPException(status_code=400, detail="上传文件为空")
    if len(data) > MAX_UPLOAD_BYTES:
        raise HTTPException(status_code=413, detail="图片过大（最大支持 25MB）")

    ts = datetime.now(timezone.utc).strftime("%Y%m%d_%H%M%S")
    rand = secrets.token_hex(4)
    filename = f"img_{ts}_{rand}{ext}"
    dest = NOTES_ASSETS_DIR / filename
    try:
        dest.write_bytes(data)
    except (PermissionError, OSError) as exc:
        _raise_fs_error("保存图片附件", dest, exc)

    clean_folder = sanitize_folder_name(folder)
    rel_prefix = "../../notes-assets/" if clean_folder else "../notes-assets/"
    return {
        "filename": filename,
        "url": f"/api/assets/{filename}",
        "relative_path": f"{rel_prefix}{filename}",
    }


@app.get("/api/assets/{filename}", dependencies=[Depends(require_auth)])
def get_asset(filename: str):
    if "/" in filename or "\\" in filename or ".." in filename:
        raise HTTPException(status_code=400, detail="非法文件名")
    path = (NOTES_ASSETS_DIR / filename).resolve()
    if not str(path).startswith(str(NOTES_ASSETS_DIR.resolve())) or not path.is_file():
        raise HTTPException(status_code=404, detail="图片不存在")
    return FileResponse(path)


@app.get("/api/health")
def health():
    return {
        "status": "ok",
        "version": APP_VERSION,
        "web_version": WEB_VERSION,
        "data_dir": str(NOTES_DATA_DIR),
        "notes_md_exists": NOTES_MD_DIR.exists(),
        "notes_assets_exists": NOTES_ASSETS_DIR.exists(),
    }


# ---------------------------------------------------------------------------
# Local RAG Endpoints
# ---------------------------------------------------------------------------

import sqlite3 as _sqlite3

from backend.rag_service import (
    OLLAMA_BASE_URL as RAG_OLLAMA_BASE_URL,
    RAG_CHAT_MODEL,
    RAG_DB_PATH,
    RAG_EMBED_MODEL,
    OllamaOfflineError,
    ask_notes,
    build_or_update_index,
    check_ollama_health,
    delete_memory,
    extract_memories_from_history,
    is_cloud_configured,
    list_memories,
)


class RagAskRequest(BaseModel):
    query: str
    top_k: Optional[int] = None  # v2.6.4: 默认走后端 RAG_TOP_K (10)
    history: Optional[List[Dict[str, Any]]] = None  # v2.6.3: Python 3.9 兼容的可选多轮历史


class MemoryExtractRequest(BaseModel):
    history: List[Dict[str, Any]] = Field(default_factory=list)


def _get_rag_index_counts() -> Dict[str, int]:
    counts = {"total": 0, "plain": 0, "encrypted": 0}
    if not RAG_DB_PATH.exists():
        return counts
    try:
        conn = _sqlite3.connect(str(RAG_DB_PATH), timeout=5.0)
        try:
            rows = conn.execute(
                "SELECT is_encrypted, COUNT(*) FROM rag_notes GROUP BY is_encrypted"
            ).fetchall()
            for is_enc, cnt in rows:
                c = int(cnt)
                counts["total"] += c
                if is_enc == 1:
                    counts["encrypted"] += c
                else:
                    counts["plain"] += c
        finally:
            conn.close()
    except Exception:
        pass
    return counts


@app.get("/api/rag/status", dependencies=[Depends(require_auth)])
def rag_status():
    online = False
    models: List[str] = []
    error_msg: Optional[str] = None
    try:
        health_info = check_ollama_health()
        online = bool(health_info.get("ok"))
        models = list(health_info.get("models") or [])
    except OllamaOfflineError as exc:
        online = False
        error_msg = str(exc)
    except Exception as exc:
        online = False
        error_msg = str(exc)

    counts = _get_rag_index_counts()
    return {
        "web_version": WEB_VERSION,
        "online": online,
        "cloud_configured": is_cloud_configured(),
        "ollama_base_url": RAG_OLLAMA_BASE_URL,
        "embed_model": RAG_EMBED_MODEL,
        "chat_model": RAG_CHAT_MODEL,
        "models": models,
        "error": error_msg,
        "db_path": str(RAG_DB_PATH),
        "indexed_total": counts["total"],
        "indexed_plain": counts["plain"],
        "indexed_encrypted": counts["encrypted"],
    }


def _run_rag_index_background(reason: str = "manual") -> None:
    """Silently run incremental RAG indexing in the background."""
    try:
        stats = build_or_update_index()
        logger.info(
            "RAG 自动增量索引完成 [%s]: 新增/更新 %d (加密标题 %d), 跳过 %d, 清理 %d",
            reason,
            stats.get("indexed", 0),
            stats.get("encrypted_indexed", 0),
            stats.get("skipped", 0),
            stats.get("deleted_removed", 0),
        )
    except OllamaOfflineError as exc:
        logger.warning("RAG 自动增量索引跳过 [%s]: 本地算力节点未在线 (%s)", reason, exc)
    except Exception as exc:
        logger.warning("RAG 自动增量索引异常 [%s]: %s", reason, exc)


RAG_SYNC_INTERVAL_SECONDS = max(10, int(os.environ.get("RAG_SYNC_INTERVAL_SECONDS", "60")))


def _rag_periodic_sync_loop() -> None:
    """Run incremental RAG sync once on startup, then every 60s (configurable)."""
    _run_rag_index_background("startup")
    while True:
        time.sleep(RAG_SYNC_INTERVAL_SECONDS)
        _run_rag_index_background("periodic_sync")


@app.on_event("startup")
def _startup_rag_sync() -> None:
    """Kick off a non-blocking daemon thread on startup + periodic 60s sync."""
    t = threading.Thread(
        target=_rag_periodic_sync_loop,
        daemon=True,
        name="heynote-rag-periodic-sync",
    )
    t.start()


@app.post("/api/rag/index", dependencies=[Depends(require_auth)])
def rag_index():
    start = time.perf_counter()
    try:
        stats = build_or_update_index()
    except OllamaOfflineError as exc:
        raise HTTPException(status_code=503, detail=f"本地算力节点未在线：{exc}")
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=f"向量索引更新失败：{exc}")
    except Exception as exc:
        logger.exception("RAG 索引更新未预期异常")
        raise HTTPException(status_code=500, detail=f"索引更新异常（{type(exc).__name__}）：{exc}")
    elapsed_ms = int((time.perf_counter() - start) * 1000)
    stats["elapsed_ms"] = elapsed_ms
    return stats


@app.post("/api/rag/ask", dependencies=[Depends(require_auth)])
def rag_ask(req: RagAskRequest):
    query = (req.query or "").strip()
    if not query:
        raise HTTPException(status_code=400, detail="问题内容不能为空")
    try:
        return ask_notes(query, top_k=req.top_k, history=req.history)
    except OllamaOfflineError as exc:
        raise HTTPException(status_code=503, detail=f"本地算力节点未在线：{exc}")
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail=f"AI 问答服务调用失败：{exc}")
    except Exception as exc:
        logger.exception("RAG 问答未预期异常")
        raise HTTPException(status_code=500, detail=f"AI 问答异常（{type(exc).__name__}）：{exc}")


# ---------------------------------------------------------------------------
# Cross-Conversation Long-Term Memory Endpoints
# ---------------------------------------------------------------------------

@app.get("/api/memory", dependencies=[Depends(require_auth)])
def memory_list():
    memories = list_memories()
    return {"memories": memories, "total": len(memories)}


@app.delete("/api/memory/{memory_id}", dependencies=[Depends(require_auth)])
def memory_delete(memory_id: int):
    deleted = delete_memory(memory_id)
    if not deleted:
        raise HTTPException(status_code=404, detail="记忆条目不存在")
    return {"ok": True, "id": memory_id}


@app.post("/api/memory/extract", dependencies=[Depends(require_auth)])
def memory_extract(req: MemoryExtractRequest):
    try:
        return extract_memories_from_history(req.history)
    except OllamaOfflineError as exc:
        raise HTTPException(status_code=503, detail=f"本地算力节点未在线：{exc}")
    except Exception as exc:
        logger.warning("长期记忆提取异常: %s", exc)
        return {"added": [], "updated": [], "skipped": True, "error": str(exc)}


# ---------------------------------------------------------------------------
# Static Frontend
# ---------------------------------------------------------------------------

@app.get("/", response_class=HTMLResponse)
def serve_index():
    index_path = FRONTEND_DIR / "index.html"
    if not index_path.exists():
        return HTMLResponse("<h1>Frontend not found</h1>", status_code=404)
    return HTMLResponse(index_path.read_text(encoding="utf-8"))
# Version: V2.3.0-heynote
