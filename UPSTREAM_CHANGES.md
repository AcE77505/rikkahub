# 相对上游的改动说明

本文档记录当前 fork 相对 `upstream/master` 的改动，便于后续维护和向上游同步。

- 远程：`origin` 是个人 fork（`AcE77505/rikkahub`），`upstream` 是原项目（`rikkahub/rikkahub`）。
- 本文档只保留**同步方法论、当前架构、维护须知、批次索引**四部分；每次改动的完整施工记录在
  [`docs/upstream-sync-history.md`](docs/upstream-sync-history.md)（第 3 节索引可跳转）。
- 历史记录里的数据库版本号、文件路径等可能已过时，**以本文档和代码为准**。

## 目录

| 节 | 内容 |
|---|---|
| 1 | 如何判断上游提交能否直接引入（同步前必读） |
| 2 | 当前架构总览 |
| 3 | 历史批次索引（关键词检索） |
| 4 | 维护注意事项 |

---

## 1. 如何判断上游提交能否直接引入（先读这一节）

同步上游时**不要**用下面这些方法判断冲突，它们都会给出错误结论：

| 错误做法 | 为什么错 |
|---|---|
| `git merge-tree --write-tree HEAD <commit>` | 合的是两条完整历史，fork 与上游的所有历史差异都会算成冲突，结果恒为「全部冲突」 |
| `git merge-tree --write-tree --merge-base=<mergeBase> HEAD <commit>` | 仍然以 fork 的历史为一方，同样会把整批历史差异算进来 |
| 按「该提交触及的文件 fork 是否改过」过滤 | 粒度太粗：同文件不同区域 git 能自动合并，会误报大量「需适配」 |
| `git log --all --grep=<主题>` | `--all` 包含 `upstream/master`，命中的往往是上游自己的提交，并非 fork 已实现 |
| 在 fork 代码里 grep 关键词 | 关键词可能来自上游合并或无关代码，不能证明该功能已引入 |

**正确做法**：把单个上游提交当成一次 cherry-pick，只用该提交自己的父提交当 merge-base。

```bash
# 能直接引入：无输出
git merge-tree --write-tree --merge-base=<commit>^ HEAD <commit>

# 有冲突：输出 CONFLICT 行，并列出冲突文件与类型
git merge-tree --write-tree --merge-base=<commit>^ HEAD <commit> | grep CONFLICT
```

- `--merge-base=<commit>^` 让 git 只比较「该提交带来的改动」与「fork 当前的树」，这才是 cherry-pick 的真实冲突。
- 注意 `merge-tree --write-tree` 即使无冲突也可能返回非 0，**必须以输出里有没有 `CONFLICT` 行判断**，不能看退出码。
- 冲突类型要看清：`content` 需要手工合并；`modify/delete` 说明一方删了文件、另一方改过，要判断是「上游删的过期测试」还是「fork 删的上游新增文件」。
- 遍历整批提交的脚本模板见历史归档第 26 节末尾。

**另外两步必查**（判断「是否已引入」而不是「是否冲突」）：

1. 先查第 3 节的批次索引，再用 `docs/upstream-sync-history.md` 里对应章节确认。手工适配合入的提交在 git 层面永远显示冲突，实际已经在 fork 里。
2. 用 `git log <fork-head> --grep=<提交主题>`（**不加 `--all`**）确认 fork 自己的历史里有没有同主题的提交。

一句话结论：**是否冲突看 `merge-tree --merge-base=<commit>^`；是否已引入看批次索引 + fork 自己的 `git log --grep`。两者不能互相替代。**

---

## 2. 当前架构总览

### 2.1 工作区（三类并存）

| 类型 | 取值 | 后端 | 说明 |
|---|---|---|---|
| 本地沙箱 | `TYPE_LOCAL` | `HostWorkspaceBackend` | Android 原生 `/system/bin/sh` + toybox，可选 termex 工具链 |
| Linux(PRoot) | `TYPE_LINUX` | `LocalWorkspaceBackend` | Ubuntu rootfs 内执行，需要下载安装 rootfs |
| SSH 远程 | `TYPE_SSH` | `SshWorkspaceBackend` | JSch 连接池 + SFTP，见 2.2 |

- 声明（declared）按类型互斥：三类各允许声明一个，可同时声明三种。
- 入口在 `WorkspacePage`：加号 → 命名新建 → 进详情页选类型。

### 2.2 SSH 工作区

采用上游 JSch 实现（`workspace/src/main/java/me/rerere/workspace/ssh/`）：

| 文件 | 职责 |
|---|---|
| `SshConfig.kt` | `SshConnectionConfig`、`SshHostKey`、`SshAuthType`、`SshRemoteOs` |
| `SshConnection.kt` | 单条连接：exec channel、SFTP、主机密钥校验、远端 OS 探测 |
| `SshConnectionPool.kt` | 按工作区复用连接，空闲 5 分钟断开，断线重连 |
| `SshShell.kt` | 带 PTY 的交互式 shell |
| `SshWorkspaceBackend.kt` | 工作区后端：命令、文件读写（原子写）、目录 |
| `SshRemotePath.kt` | Windows 盘符/UNC 路径识别与规范化 |

`SshRunner` 已裁剪为只管**密钥与命令模板**（`ensureKeyPair` / `exportKeyPair` / `importKeyPair` / `setupCommand` / `reconnectCommand` / `importKeyCommand`），不再负责连接。

关键行为：

- **只支持密钥认证**，不提供密码/passphrase 入口。
- **不用 Keystore**：私钥是 `files/ssh/id_ed25519` 明文文件，`ssh_config.encryptedPrivateKey` 存明文。
- **主机指纹首次自动接受**，之后变化即拒绝（不用弹窗确认）。
- **支持跳板机**（`SshJumpHostConfig`）。
- **Windows 远端**：先探测 `cmd /c ver`（避免 Git for Windows 的 `uname` 把 Windows 判成 POSIX），Windows 走 `cmd.exe`，路径用 `C:/...` 形式。
- **AI 可直接写文件**：用 SFTP 临时文件 + rename 原子写，避免断线留下残缺文件。

### 2.3 功能模块

| 模块 | 主要内容 | 主要文件 |
|---|---|---|
| 工作区工具 | 基础组无前缀，Linux 组 `linux_`，SSH 组 `ssh_` | `WorkspaceTools`、`LocalTools` |
| 工作区提示词 | 单模板按声明的工作区渲染 1～3 段 | `WorkspaceReminderTransformer`、`SettingWorkspacePromptPage` |
| 记忆文件 | 结构化条目编辑、拖动排序、多选删除、路径修改 | `MemoryBlocks`、`MemoryFilePage`、`MemoryRepository` |
| 助手预设 | 多组系统提示词、多组预设对话 | `Assistant.kt`、`AssistantPromptPage` |
| 助手导出/导入 | 原生助手 JSON、第三方对话配置 | `AssistantSerializer`、`AssistantImporter` |
| 助手配置工具 | AI 读写其他助手（含其记忆文件） | `AssistantConfigTools` |
| 数据备份分项 | 按选项+资源两层导出恢复 | `BackupItem`、`BackupManager`、`DatabaseBackupTables` |
| DeepSeek 导入 | App 导出格式 ZIP 解析、变动识别 | `DeepSeekImporter`、`DeepSeekImportPreviewActivity` |
| 系统事务 | `system_intent` 聚合六种系统调用 | `SystemIntentTool` |
| 定位 | `get_current_location`，返回三套坐标系 | `LocationTool`、`GeoCoordinates` |
| 动态工具 | 体积超阈值改由 `search_tools` / `call_tool` 按需检索 | `dynamic/`、`ChatRequestFactory` |
| 请求前缀 | 查看每轮请求开头的固定内容，默认关闭 | `ChatRequestPrefixPage` |
| 插话 | 生成中途插入用户消息 | `ConversationInbox`、`ChatService` |
| obscura | 内置无头浏览器 CLI，编译期可选 | `app/src/main/assets`、`jniLibs` |

---

## 3. 历史批次索引

完整记录见 [`docs/upstream-sync-history.md`](docs/upstream-sync-history.md)（章节号与下方一致）。

| # | 日期 | 简要说明 | 关键词 |
|---|---|---|---|
| 1–3 | 2026-10 至 11 | 早期 fork 改动：SSH 工作区（旧 `SshRunner` 实现）、工作区工具/声明/提示词、记忆文件结构化编辑 | `SshRunner`（已废弃）、`WorkspaceTools`、`WorkspaceReminderTransformer`、`MemoryBlocks`、`contentWithBody` |
| 5 | 11-08 | 批次总览：minSdk 26→24 + desugaring、API 26 接口替换 | `minSdk 24`、`desugar_jdk_libs`、`SymlinkCompat`、`AudioFocusController` |
| 6 | 11-08 | 未纳入 Git 的构建产物说明 | `pnpm`、`web-ui`、`build/outputs` |
| 7 | 11-08 | 上游 3.1.2 同步（82 提交，60 冲突） | `3.1.2`、`BetterText`、`ConversationInbox`、`terminal` 模块 |
| 8 | 11-08 | 后台 Shell，按 fork 的 HostShellRunner 重实现 | `BackgroundShell`、`WorkspaceBackgroundCommand`、`run_in_background` |
| 9 | 11-08 | 对话地图多选 | `ChatListPreview`、`ChatSelectionState`、`TriStateCheckbox` |
| 10 | 11-08 | 长按会话导出 | `ChatDrawer`、`exportTarget`、`ChatExportSheet` |
| 11 | 11-08 | 数据备份分项（选项+资源两层） | `BackupItem`、`BackupFields`、`DatabaseBackupTables` |
| 12 | 11-08 | 渐变背景动画跟随生命周期 | `MeshGradientBackground`、`Animatable`、`rememberAppLifecycleState` |
| 13 | 11-10 | DeepSeek 官方网页导出导入（后被第 19 节切换为 App 格式） | `DeepSeekImporter`、`conversations.json`、`DeepSeekImportPreviewActivity` |
| 14 | 11-11 | 其他助手的记忆工具 | `AssistantConfigTools`、`memory_*` 工具组 |
| 15 | 11-11 | 上游 3.2.0 同步（22 提交，17 冲突） | `3.2.0`、`90269e39` |
| 16 | 11-13 | Skills 导入改用 Git Trees API | `SkillsVM`、`Git Trees API`、`Chatbox` |
| 17 | 11-13 | 工具提示词编辑页 | `toolDescriptionOverrides`、`toolSystemPromptOverrides` |
| 18 | 11-17 | 上游 3.3.0 同步分析（只调查，未合并） | `3.3.0`、`eb33917e`、冲突分类 |
| 19 | 11-17 | DeepSeek 导入切换为 App 导出格式 | `DeepSeekImporter`、`app/src/legacy` |
| 20 | 11-17 | 3.3.0 第一批合入与剩余项 | `Gemini thoughtSignature`、`Vertex Interactions`、`ProviderConnectionTester` |
| 21 | 11-17 | 3.3.0 第二批：`message_node` 索引、SafeMode、版本号 | `message_node`、`c1c3c4d1`、`versionCode 197` |
| 22 | 11-17 | obscura Android 构建与浏览器 CLI | `obscura`、`AcE77505/obscura`、`android-v0.2.7` |
| 23 | 11-23 | 日志导出到本地 | `recentLogs`、`Logging.kt` |
| 24 | 11-23 | 提示词精简（28.5K → 19.2K 字符） | `system prompt`、`-33%`、记忆/工作区/技能段 |
| 25 | 11-23 | obscura 编译期可选 | `INCLUDE_OBSCURA`、`libobscura.so`、`jniLibs` |
| 26 | 11-24 | 上游 3.3.1 同步（35 提交，其中 16 个新） | `3.3.1`、`2435dbdf`、遍历脚本模板 |
| 27 | 11-25 | 系统事务、定位、请求前缀、动态工具 | `system_intent`、`get_current_location`、`ChatRequestPrefixPage`、`search_tools` |
| 28 | 11-28 | 插话功能与日志诊断 | `Steer`、`ConversationInbox`、插话投递链路诊断 |
| 29 | 12-01 | 加回 Linux(PRoot) 工作区（PR #3） | `WorkspaceBackend`、`LocalWorkspaceBackend`、`HostWorkspaceBackend`、`ProotShellRunner`、`libproot` |
| 30 | 12-08 | SSH 迁移到上游 JSch 实现（PR #4） | `SshConnectionPool`、`SshWorkspaceBackend`、原子写、`SshRemoteOs` |
| 31 | 12-09 | Windows 远端 `ssh_shell` 失效修复 | `detectRemoteOs`、`classifyRemoteOs`、`windowsCommandLine`、`%~1` |
| 32 | 12-10 | 更新提示收起为一行、关闭状态改为进程级；复制消息带上工具调用 | `UpdateCard`、`dismissedVersions`、`toMarkdown` |
| 33 | 12-11 | HTTP 524（Cloudflare 源站超时）纳入自动重试，非 JSON 错误体也保留状态码 | `isRetryableFailure`、`HttpException.httpCode`、`toHttpException` |
| 34 | 12-11 | MCP 详情页「启用」开关改为即时写回，关闭后已开的对话立即失去该服务器工具 | `SettingMcpDetailPage`、`onEnableChange`、`McpCommonOptions.enable`、`reconcile` |
| 35 | 12-12 | `read_file` 增加读取大小上限与超限处理，三套工作区共用 | `readFileLimitBytes`、`ReadFileOverflowBehavior`、`setting_tools_read_limit` |
| 36 | 12-12 | 修正 `search_tools` 提示词：运行时与设置页同源，「未知工具先检索」真正生效 | `DEFAULT_SEARCH_TOOLS_SYSTEM_PROMPT`、`DynamicToolEntries`、`ToolPromptCatalog` |
| 37 | 12-12 | 调研留存：插件中心与动态加载 `.so`、Android 6（API 23）兼容性 | `plugin-center-and-dynamic-native-loading.md`、`android6-api23-compatibility.md` |

---

## 4. 维护注意事项

### 4.1 数据库

- **当前版本 36**（`AppDatabase.version = 36`），关键迁移与 schema 必须同步修改：
  - `Migration_32_33`：`workspaces` 表加 `type`、`ssh_*` 四列
  - `Migration_34_35`：`message_node` 复合索引
  - `Migration_35_36`：`ssh_*` 四列合并为 `ssh_config`（JSON），同时把 `files/ssh/id_ed25519` 读入该字段
- **31→32 是手写迁移**（`Migration_31_32`），不走 `AutoMigration`；注释里有说明，不要"修正"成自动迁移。
- 上游 schema 停在 34，本 fork 已到 36。若上游将来出 35，需顺延为本 fork 的 37 并补 `Migration_36_37`。
- `app/schemas/` 下的 JSON 是 Room 编译期校验用，**不能删**，否则手写迁移会报 `Room cannot verify the data integrity`。

### 4.2 工作区

- **声明语义**：`declared` 不是全局唯一，而是三类各自最多一个。不要恢复全局清除逻辑；取消声明只清自己（`clearDeclaredById`）。
- **工具名**：基础组 `read_file` / `write_file` / `edit_file` / `shell`；Linux 组 `linux_*`；SSH 组 `ssh_*`。旧名 `workspace_*` 必须继续兼容（执行、UI 渲染、审批三处）。
- **提示词**：设置页预览与请求链路共用 `buildWorkspacePromptSections`，改渲染逻辑时不能只改一处。
- **已知缺口**：SSH 工作区下，详情页「文件」标签、CWD 选择器、历史消息「已编辑文件」导出仍走本地路径；远程输出的超长截断仍落盘到本地 `.tool_outputs`。

### 4.3 SSH 专用

- **命令模板**在 `workspace/src/main/assets/ssh/`（7 个 `.sh`），占位符 `{{public_key}}` / `{{port}}` / `{{start_script}}`；改命令只改 assets，不触发 Kotlin 重编译。
- **密钥**固定 `files/ssh/id_ed25519`；`ensureKeyPair()` 只在文件缺失时生成，所有 SSH 工作区共用同一对。
- **初始化/重连命令**里的 `pgrep -x sshd || sshd` 不会重启已运行的 sshd，因此多台设备可同时连同一远端；`authorized_keys` 支持多把公钥。
- **换设备**：配置可随备份恢复，但私钥不一定；通常需在新设备执行自己的初始化命令，或手动导入同一对 `id_ed25519`。
- **凭据是明文**：不用 Keystore 的代价。导出备份时需提示用户妥善保管。

### 4.4 记忆正文

- 条目编辑只改 body，必须用 `MemoryFile.contentWithBody`（保留原始 frontmatter），不要改回 `contentWith`。
- `[stated]` 是内部标记：列表隐藏，`joinMemoryBlocks` 保存时补回。
- 48KB 限制只拦「变大」的写入；排序、删除不会因 frontmatter 重排触发限制。
- 正文编辑即时保存，左侧「取消」只返回、不回滚。

### 4.5 构建与 API 下限

- **minSdk 24**，依赖 core library desugaring；不要关闭 `isCoreLibraryDesugaringEnabled`，否则 `java.time` 在 API 24/25 上会崩。
- 新增代码不要直接用 `java.nio.file`、`Process.waitFor(timeout, unit)`、`AudioFocusRequest` 等 API 26+ 接口；优先复用 `SymlinkCompat`、`AudioFocusController`、`exitValue()` 轮询。
- `WorkspaceFileSystem` 的 glob 是自实现，语义与 `PathMatcher` 接近但不完全等价；改匹配逻辑要补测试。
- 上游 `terminal` 的 `LocalPtyTransport` 读 `/proc/<pid>/stat` 原用 API 26 接口，已改成 `FileInputStream`；同步 `terminal` 时注意别被覆盖回去。
- 没有 pnpm 的环境可用 `-x :web:buildWebUi` 跳过 Web UI 构建，但会影响内置静态资源。
- **shell 输出解码**：`StreamCollector` 先收原始字节，`text()` 时先按 UTF-8 严格解、失败退回 GBK（中文 Windows 的 cmd 报错是 GBK）。改这块别退回 `bufferedReader()`。

### 4.6 助手与工具

- **助手预设**：`presetMessages` 是无分组时的兼容来源，新数据用 `presetMessageGroups`；`presetGroupId` 只影响本次创建。有效系统提示词一律走 `effectiveSystemPrompt()`。
- **assistant_config**：只允许改其他助手；`update_assistant` 的数组字段是 upsert，只有 `replace_*` 才清空；长文本走本地文件路径传递。
- **su 与工具链**：`$PREFIX/su-shim/su` 必须排在工具链 `bin` 之前，否则 `su -c '复合命令'` 会命中 termex 的包装脚本。`SU_COMMAND` / `SU_ARGUMENTS` 继续注入，`su2` 依赖它们。
- **MCP 开关语义**：服务器「启用」（`McpCommonOptions.enable`）与单个工具开关（`McpTool.enable`）在任何模式下都是硬条件，动态工具只放宽「会话抽屉里选没选」（`includeAll`）。设置 → MCP 详情页的「启用」必须即时写回设置，不能只改页面草稿等「保存」；名称/请求头才走保存。详见历史第 34 节。
- **动态工具提示词**：`search_tools` 的 description 与 systemPrompt 默认值只存放在 `ToolPromptCatalog.kt` 的两个常量里（`DEFAULT_SEARCH_TOOLS_DESCRIPTION`、`DEFAULT_SEARCH_TOOLS_SYSTEM_PROMPT`），设置页与运行时都引用它们。**不要**再在 `DynamicToolEntries` 里内联一份文案或让 systemPrompt 兜底成空串——那样设置页会展示一段从未下发的规则。详见历史第 36 节。
- **`read_file` 大小上限**：`readFileLimitBytes`（`-1` = 不限制）与 `readFileOverflowBehavior` 是三套工作区共用的设置，档位在 `READ_FILE_LIMIT_BYTES_OPTIONS`。上限之外始终有一条 8MB 的 OOM 保护线（`MAX_READ_FILE_BYTES`），它不可配置。远端读取必须用 `head -c` 取前缀，别退回 `backend.readText`（其 512KB 上限会卡住高阈值）。详见历史第 35 节。

### 4.7 消息里的路径链接

- `rikkahub-path:` 是**渲染期临时 Markdown 字符串**里的内部链接标记（`linkifyPaths` 生成、`Markdown.kt` 的 `pathLinkWidget` 消费），只存在于 `MarkdownBlock` 的局部变量；消息正文/数据库/复制/导出/Web 端拿到的都是原文。
- 曾尝试在 `MarkdownDocument` 节点上挂链接，但在 BetterText 0.1.5 下路径不可点击，已回退到字符串方案。要再试节点级方案，先在真机验证 `inlineLink` 组件确实被调用。
- `stripInternalPathLinks` / `withoutInternalPathLinks` 是防御模型模仿和旧数据的兜底，新增用户可见出口时仍应调用。

### 4.8 Phone Use（AI 操作屏幕）

- **该功能永远不会纳入修改范围**，除了从上游按例同步。不要为了 `minSdk 24`、渠道差异或本地需求单独改造它。
- 兼容性完全由上游决定：只支持 github 渠道、Android 11+（`PhoneUseManager.isSupported = !IS_PLAY_STORE && SDK_INT >= R`），依赖 API 30 的 `takeScreenshot` 与 `ACTION_IME_ENTER`。
- 同步时整块接受其实现（工具、无障碍服务、UI、字符串、`app/src/github` 源集）；冲突按上游语义合并，不保留 fork 分支。唯一允许的本地改动是「为合并通过而必需的机械修改」（如 `assistant.localTools` → `enabledTools`、补 import），不改行为。

### 4.9 维护策略

- 每次改动/同步完成后：更新第 3 节索引（一行）→ 完整记录追加到 `docs/upstream-sync-history.md`。
- 主文档只在**架构或维护规则变化**时改；单纯的功能增量走索引 + 归档，避免主文档再膨胀。
