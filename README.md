<div align="center">
  <img src="android/app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="96" alt="黑笔记 HeyNote Logo" />
  <h1>黑笔记 · HeyNote</h1>
  <p>基于 WebDAV 同步与 Markdown 主源架构的私有化笔记应用（Android 客户端 + Docker Web 端编辑器）</p>

  <p>
    <img src="https://img.shields.io/badge/Version-v2.6.9--heynote-121212?style=for-the-badge" alt="Version" />
    <img src="https://img.shields.io/badge/Android-7.0%2B_(API_24%2B)-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 7.0+" />
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-AGPL_v3-blue?style=for-the-badge&logo=gnu" alt="AGPL v3 License" /></a>
  </p>
</div>

**黑笔记（HeyNote）** 是一款离线优先、基于 **WebDAV 同步 + Markdown 主源架构** 的私有化笔记应用（含 **Android 客户端** 与 **Docker Web 端编辑器**），专为群晖 NAS / 自建 WebDAV 多设备同步与高隐私场景打造。支持普通笔记与端到端加密私密空间，无账号体系、无第三方云端绑定。

---

## 核心特性

- **WebDAV 双向同步 + 仓库签名与熔断保护**：
  - 支持 **双向同步 / 仅上传 / 仅下载** 三种模式；在 WebDAV 根目录引入 `.heynote_vault.json`（`vaultId` UUID），切换局域网 IP / ZeroTier / 反代域名时静默识别为同一仓库并保留缓存与 ETag。
  - 内置 `mass_deletion_guard` 硬熔断（待删 >= 10 且占比 > 50% 自动中止）、未同步状态保护（跳过 `LOCAL_ONLY` / `PENDING`）、软删除标记（`deletedBy = "sync_prune"`）以及 `UPLOAD_ONLY` 冲突另存 `(1)` 副本（全新 UUID）。
- **`notes-md/` 方案 A 命名规范**：
  - Android 与 Web 端统一采用 `标题__<id前8位>.md`（YAML Frontmatter 保留完整 `id`，兼容 `miui_12` 等历史短 ID），彻底避免同标题笔记互相覆盖。
  - 默认开启 Markdown 自动同步（不覆盖用户已手动关闭的选择）。
- **端到端加密私密空间（`ENC_V1` / `ENC_V2`）**：
  - 支持生物识别/锁屏凭据与跨端主密码解锁，采用 **AES-256-GCM + PBKDF2-HMAC-SHA256**，与 Web 端 Web Crypto API 100% 互通；仅在私密空间内动态启用 `FLAG_SECURE` 防截屏保护。
- **备份与恢复闭环**：
  - 「备份与恢复 → 服务器备份」支持一键 **「备份到服务器」**（上传至 `<base>/backups/`）与「从服务器恢复」。
  - 本地与服务器备份文件名前缀统一为 `heynote_backup_*.json`，同时完全兼容旧版 `simplenotes_backup_*.json` 导入。
- **透明背景视觉图标**：
  - 全密度 `mipmap-*` 图标与 `ic_heynote_logo.png` 采用真透明底 PNG 原图直出（无白底、无多余缩放留白），桌面视觉大小与系统其他应用一致。

---

## v2.6.9-heynote 重点更新

- **全密度透明背景新图标适配**：更新全部 16 张各密度 PNG（无白底、100% 原图比例直出），修复桌面与「关于 App」显示偏小/旧图问题。
- **私密空间解密性能大幅优化**：API 26+ 纯 ASCII 密码优先走 Android 原生 `SecretKeyFactory`（`PBKDF2WithHmacSHA256`）并保留 RFC 2898 自动回退；引入会话级派生密钥与明文双重内存缓存（锁定时立即清零销毁）；列表解密改用 `Dispatchers.Default` 并发执行，并新增「正在解密私密笔记…」加载指示器。
- **存量 `notes-md/` 方案 A 迁移完成**：服务器 423 篇笔记已完成 `标题__<id前8位>.md` 规范命名迁移，零冲突、兼容历史短 ID。
- **备份闭环与默认项优化**：补全「备份到服务器」、默认开启 Markdown 自动同步、统一备份文件名前缀为 `heynote_backup_`。
- **数据一致性修复**：恢复 4 篇误标软删除的笔记（`会做的面食`、`未命名笔记`、`泰式打抛饭`、`羊肉汤`），确保跨端数量一致。

---

## 目录说明与同步迁移工具

- `android/`：Android 客户端源码（Kotlin + Jetpack Compose）
- `web-editor/backend/`：Web 端 FastAPI 后端（直接读写 `notes-md/` 与 `notes-assets/`）
- `web-editor/frontend/`：Web 端单页编辑器
- `web-editor/tools/migrate_md_scheme_a.py`：存量 `notes-md/` 方案 A 命名迁移工具（**默认只读 `--dry-run`**，绝不覆盖目标文件）：

```bash
# 1. 只读预览迁移计划（默认 dry-run）
python web-editor/tools/migrate_md_scheme_a.py --root "/path/to/notes-md"

# 2. 确认无冲突后执行正式重命名
python web-editor/tools/migrate_md_scheme_a.py --root "/path/to/notes-md" --apply
```

---

## 本地构建

### 环境要求
- JDK 17+
- Android SDK（`minSdk 24` / `targetSdk 36`）

### 构建 Debug APK

```bash
cd android

# Windows (PowerShell / CMD)
.\gradlew.bat :app:assembleStandardDebug

# Linux / macOS
./gradlew :app:assembleStandardDebug
```

构建产物默认输出路径：`android/app/build/outputs/apk/standard/debug/app-standard-debug.apk`

---

## 项目信息

- **应用名称**：黑笔记（HeyNote）
- **应用包名（Application ID）**：`com.jonawen.heiheinotes`
- **当前版本**：`v2.6.9-heynote`
- **维护者**：[jonawen-code](https://github.com/jonawen-code)
- **项目仓库**：[https://github.com/jonawen-code/heihei-notes](https://github.com/jonawen-code/heihei-notes)

---

## 开源协议与初始代码来源

- 本项目遵循 **GNU Affero General Public License v3.0 (AGPL-3.0)** 开源协议，详见 [LICENSE](LICENSE)。
- **初始代码来源**：本项目基于开源项目 [Simple Notes Sync](https://github.com/inventory69/simple-notes-sync)（AGPL-3.0）的初始代码进行二次开发与定制。
