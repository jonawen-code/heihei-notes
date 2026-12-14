<div align="center">
  <img src="android/app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="96" alt="黑笔记 HeyNote Logo" />
  <h1>黑笔记 · HeyNote</h1>
  <p>面向多端私有化部署的轻量级 Android Markdown 记事本</p>

  <p>
    <img src="https://img.shields.io/badge/Version-v2.0.0--heynote-121212?style=for-the-badge" alt="Version" />
    <img src="https://img.shields.io/badge/Android-7.0%2B_(API_24%2B)-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 7.0+" />
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-AGPL_v3-blue?style=for-the-badge&logo=gnu" alt="AGPL v3 License" /></a>
  </p>
</div>

**黑笔记（HeyNote）** 是一款离线优先、支持私有化 WebDAV 同步的 Android Markdown 记事本，专为**群晖 NAS / 自建 WebDAV 多设备同步**与**高隐私本地存储**场景深度定制。无账号体系、无第三方云端绑定、无数据追踪。

---

## 核心特性

### 1. 多模式 WebDAV 私有化同步（适配群晖 NAS）
- **三种同步模式与覆盖策略**：支持 **双向同步**、**仅上传**（可选是否覆盖服务器同名文件）、**仅下载**（可选是否以服务器为准覆盖本地），内置新设备首次连接防误删保护。
- **可靠的增量同步机制**：单向与双向同步游标严格隔离，基于服务端 `ETag` 与文件大小（`Content-Length`）检测变更，消除跨设备系统时钟偏移造成的漏同步问题。
- **标准 Markdown + YAML Frontmatter**：笔记以 `.md` 文件镜像存储，完整读写 `created` / `modified` 真实历史时间戳、`labels` 标签数组、`isFavorite` 收藏与 `isPrivate` 私密标记。

### 2. AES-256 密文私密空间与隐私保护
- **独立私密空间**：通过系统生物识别（指纹/人脸）或锁屏凭据解锁，进入后仅展示私密笔记；退出私密空间或切入后台自动重新锁定并清理内存明文状态。
- **端侧加密存储**：私密笔记正文通过 Android Keystore 生成的主密钥进行 **AES-256-GCM** 加密，本地存储与 NAS 同步文件均为密文；普通首页列表、全局搜索及桌面小组件默认完全隔离隐藏。
- **动态防截屏（`FLAG_SECURE`）**：普通笔记正常支持截屏，仅在查看/编辑私密笔记时动态开启系统防截屏保护。

### 3. 所见即所得（WYSIWYG）编辑与防误触设计
- **浏览态与编辑态分离**：点击已有笔记默认进入只读浏览模式（不误弹键盘），点击新建按钮直接进入编辑模式。
- **实时富文本渲染**：编辑状态下直接呈现粗体、斜体、标题层级、`==荧光笔高亮==`、局部待办复选框（`- [ ]`）以及按实际位置原地内嵌的图片预览，底层仍保持 100% 纯标准 Markdown 格式无缝存储。
- **常驻格式工具栏与防误改保护**：编辑态底部常驻快捷工具栏（支持加粗、斜体、荧光笔高亮、当前行待办切换等，随键盘自动顶起）；支持全操作撤销/重做（Undo/Redo），撤回至原始状态时保持历史 `modified` 时间戳不变，保存与删除均提供二次确认。

### 4. 高效组织、批量管理与高清长图导出
- **多维标签与快捷筛选**：顶部 `🏷️` 下拉单选标签筛选（含笔记计数）、独立星标收藏（区分于置顶）、待办（含 Markdown 复选框）与颜色筛选、双列瀑布流/单列列表及摘要行数一键切换。
- **批量操作**：长按多选支持批量贴标签、批量 AES-256 加密移入私密空间、改色、归档、移动文件夹与删除。
- **多格式导出与统计**：支持导出 `.md`、`.txt` 及 **1080px 固定宽度高清长图**直接分享；设置页内置本地笔记数量、含图笔记数、附件张数与存储占用空间实时统计面板。

### 5. 手机 / 平板跨屏自适应排版
- **响应式布局**：手机竖屏保持单栏/双列卡片流；平板横屏（宽度 `>= 600dp`）自动切换左右双栏（List-Detail），右侧正文限制最大阅读宽度居中排版。
- **四档本机字号缩放**：支持 `0.9x` / `1.0x` / `1.15x` / `1.3x` 全局字号调节（仅保存在本机，不污染多端同步配置）。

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

构建产物默认输出路径：
```text
android/app/build/outputs/apk/standard/debug/app-standard-debug.apk
```

---

## 项目信息

- **应用名称**：黑笔记（HeyNote）
- **应用包名（Application ID）**：`com.jonawen.heiheinotes`
- **当前版本**：`v2.0.0-heynote`
- **维护者**：[jonawen-code](https://github.com/jonawen-code)
- **项目仓库**：[https://github.com/jonawen-code/heihei-notes](https://github.com/jonawen-code/heihei-notes)

---

## 开源协议与初始代码来源

- 本项目遵循 **GNU Affero General Public License v3.0 (AGPL-3.0)** 开源协议，详见 [LICENSE](LICENSE)。
- **初始代码来源**：本项目基于开源项目 [Simple Notes Sync](https://github.com/inventory69/simple-notes-sync)（AGPL-3.0）的初始代码进行二次开发与定制。
