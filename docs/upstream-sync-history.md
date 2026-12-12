# 上游同步历史（批次日志归档）

本文件是 [`UPSTREAM_CHANGES.md`](../UPSTREAM_CHANGES.md) 的历史批次归档，
按时间顺序保留每一次改动 / 上游同步的完整施工记录。

主文档只保留同步方法论、当前架构与维护须知；需要查「某个改动当初怎么做的、
为什么这么做」时再来这里搜关键词。批次索引见主文档第 3 节。

> 注意：本文件是历史记录，其中的数据库版本号、文件路径等可能已过时，
> 以主文档和代码为准。

---

## 1. SSH 远程工作区

### 1.1 新增文件

| 文件 | 类型 | 内容 |
|---|---|---|
| `workspace/src/main/java/me/rerere/workspace/SshRunner.kt` | 新增 | `SshTarget`、`SshKeyPair`、`SshKeyBackup`、`SshStat`、`SshEnvironment`、`SshTerminalCommand`；SSH 密钥生成/备份导出/导入恢复、Termux/Linux 初始化与重连命令（从 assets 读取）、测试连接、交互式终端命令、远端命令执行、文件读写/stat/delete、路径解析 |
| `app/src/main/java/me/rerere/rikkahub/ui/pages/extensions/workspace/SshKeyPage.kt` | 新增 | SSH 密钥管理页：公钥查看/复制、导出明文备份（含私钥）、导入恢复（覆盖确认、仅免密 OpenSSH 私钥） |
| `workspace/src/main/assets/ssh/*.sh`（6 个） | 新增 | Termux/Linux 的 setup、start、reconnect 命令模板；占位符 `{{public_key}}`、`{{port}}`、`{{start_script}}` |
| `app/src/main/java/me/rerere/rikkahub/data/db/migrations/Migration_32_33.kt` | 新增 | `workspaces` 表新增 `type`、`ssh_host`、`ssh_port`、`ssh_username`、`ssh_root` |
| `app/schemas/me.rerere.rikkahub.data.db.AppDatabase/33.json` | 新增 | Room schema 33 |

### 1.2 数据库与实体（修改）

| 文件 | 增/删/改 | 具体位置与改动 |
|---|---|---|
| `data/db/entity/WorkspaceEntity.kt` | +52 | 新增 `type` / `sshHost` / `sshPort` / `sshUsername` / `sshRoot`；新增 `isSsh`、`sshTarget()`（要求 host+username）、`sshCommandTarget()`（只要求 host，用于复制初始化命令）、`TYPE_LOCAL` / `TYPE_SSH` |
| `data/db/dao/WorkspaceDAO.kt` | +30 / -10 | 新增 `getDeclaredByType`、`declaredFlow(): Flow<List>`、`clearDeclaredByType`、`clearDeclaredById`、`setSshConfig`；`setDeclared` 只清同类型声明 |
| `data/db/AppDatabase.kt` | 1 / 1 | 数据库版本 32 → 33 |
| `data/db/AppDatabaseFactory.kt` | +2 | 注册 `Migration_32_33` |

### 1.3 仓库与执行（修改）

| 文件 | 增/删/改 | 具体位置与改动 |
|---|---|---|
| `data/repository/WorkspaceRepository.kt` | +147 / -6 | `getDeclared(type)` / `getDeclaredLocal()` / `getDeclaredSsh()`；`setDeclared` 取消时只清自己；`setSshConfig` 在类型变化时检查目标类型是否已有其他声明；`isSshAvailable`、`sshSetupCommand`、`sshReconnectCommand`、`testSshConnection`；`executeCommand` 增加 SSH 分支；新增 `executeSandboxCommandWithSettings` |
| `workspace/src/main/java/me/rerere/workspace/WorkspaceManager.kt` | +49 | 新增 `executeCommandIn(dir, ...)`：在任意目录（沙箱）执行命令，HOME 指向该目录、TMPDIR 为 `.tmp` |
| `di/RepositoryModule.kt` | +14 / -2 | 注入 `SshRunner`（密钥目录 `files/ssh`，传入 `context.assets` 读取命令模板）、`sandboxRoot`（`files/sandbox`）、`WorkspaceRepository` 新参数 |
| `di/AppModule.kt` | 1 / 1 | `LocalTools` 构造增加 `sshRunner` 参数 |

### 1.4 UI（修改）

| 文件 | 增/删/改 | 具体位置与改动 |
|---|---|---|
| `ui/pages/extensions/workspace/WorkspaceDetailPage.kt` | +287 / -41 | 新增 Connection 分组：类型开关、Host/Port/Username/Remote directory、保存、测试连接；新增「你用的是 Termux 还是一般 Linux？」及两套初始化/重连按钮；切换成功 Toast；SSH 下隐藏本地目录、Linux 工具链、终端 HOME、本地命令环境，仅保留只读 SSH 远程环境说明；终端图标恢复并支持 SSH；SSH 命令环境分组新增「SSH 密钥」入口 |
| `RouteActivity.kt` | 修改 | 新增 `Screen.SshKey` 路由与 `SshKeyPage` entry |
| `ui/pages/extensions/workspace/WorkspaceDetailVM.kt` | +83 / -6 | `setSshConfig` 失败提示与切换成功 Toast（`notice`）；`sshSetupCommand(SshEnvironment)` / `sshReconnectCommand(SshEnvironment)`；测试连接结果 |
| `ui/pages/extensions/workspace/WorkspaceTerminalSession.kt` | +49 / -2 | SSH 工作区分支 `createSshTerminalSession`：把 `ssh -tt` 作为 `TerminalSession` 的子进程，PTY 直接连远端 shell |
| `ui/pages/extensions/workspace/WorkspacePage.kt` | +6 / -4 | 声明列表改为支持本地/SSH 各一个；同类型互斥提示；顶部新增「SSH 密钥」入口 |
| `ui/pages/extensions/workspace/WorkspaceVM.kt` | 2 / 2 | `declared` 从单个变为 `List<WorkspaceEntity>` |
| `ui/components/ai/FilesPicker.kt` | +33 / -18 | 聊天页工作区选择显示两个已声明工作区；声明按类型切换 |
| `ui/components/ai/WorkspaceSelectSheet.kt` | +53 / -15 | 选择器按「本地 / SSH」分组，每组各自有「不声明」项 |

---

## 2. 工作区工具、声明与提示词

### 2.1 工具（修改）

| 文件 | 增/删/改 | 具体位置与改动 |
|---|---|---|
| `data/ai/tools/WorkspaceTools.kt` | +220 / -49 | `SSH_TOOL_PREFIX = "ssh_"`；`shell` 取代 `workspace_shell`；`LEGACY_WORKSPACE_TOOL_ALIASES` 增加 `workspace_shell → shell`；`baseWorkspaceToolName`；审批解析兼容旧 key 与 `ssh_` 前缀；工具名由 `toolPrefix` 生成；`WorkspaceToolContext.rootDescription`；无工作区时 shell 走 sandbox；远程文件读写（read/write/edit）与命令分支；远程 `cwd` 相对 `remoteRoot` |
| `data/ai/tools/local/LocalTools.kt` | +55 / -20 | 同时构建两组工具：本地组（声明本地工作区，否则 sandbox）+ SSH 组（`ssh_` 前缀，仅在声明且参数完整时挂载）；两组共用工具开关 |
| `data/ai/tools/ChatToolFactory.kt` | +7 / -5 | 改为读取本地声明工作区；输出截断目录在无本地工作区时回落 sandbox |

### 2.2 兼容旧工具名（修改）

| 文件 | 增/删/改 | 具体位置与改动 |
|---|---|---|
| `ui/components/message/tools/ToolUI.kt` | +4 | `resolve` 先剥离 `ssh_` 前缀，再查旧名映射 |
| `ui/components/message/tools/WorkspaceToolUIs.kt` | 1 / 1 | `ShellToolUI.toolName`：`workspace_shell` → `shell` |
| `ui/pages/setting/SettingToolsPage.kt` | 1 / 1 | 审批项 `workspace_shell` → `shell` |
| `service/ChatNotificationManager.kt` | +3 / -2 | shell 超时通知用 `baseWorkspaceToolName(...) == "shell"` 识别 |
| `ui/components/message/ChatMessageEditedFiles.kt` | +1 | 编辑文件列表识别 `ssh_write_file` / `ssh_edit_file` |

### 2.3 提示词（修改）

| 文件 | 增/删/改 | 具体位置与改动 |
|---|---|---|
| `data/ai/transformers/WorkspacePrompt.kt` | +10 / -2 | 默认模板改用 `shell`；`renderWorkspacePrompt` 新增 `dropLinesWith`，用于远程段删除 skills/upload 行 |
| `data/ai/transformers/WorkspaceReminderTransformer.kt` | +215 / -105 | 抽出 `buildWorkspacePromptSections`（设置页预览复用）：本地段 + 远程段分别渲染；无声明时输出 sandbox `<file_tools>`；远程段 `workspace_dir = user@host:port:root`、工具名带 `ssh_`、删除本机 skills/upload 行；仅本地段注入 AGENTS.md |
| `ui/pages/setting/SettingWorkspacePromptPage.kt` | +93 / -4 | 新增渲染说明、「实际注入预览」（与请求链路共用同一函数）、占位符分组（通用 / 仅本地有效） |

---

## 3. 记忆文件

### 3.1 新增文件

| 文件 | 类型 | 内容 |
|---|---|---|
| `app/src/main/java/me/rerere/rikkahub/data/model/MemoryBlocks.kt` | 新增 | `MemoryBlock.Entry` / `MemoryBlock.Raw`；`parseMemoryBlocks` 把正文拆成列表项与只读块；`joinMemoryBlocks` 拼回；`[stated]` 在界面隐藏、保存时补回 |

### 3.2 数据层（修改）

| 文件 | 增/删/改 | 具体位置与改动 |
|---|---|---|
| `data/model/MemoryFile.kt` | +14 | 新增 `contentWithBody(newBody)`：只替换正文、保留原始 frontmatter，避免排序/删除条目时重新序列化导致文件变大 |
| `data/repository/MemoryRepository.kt` | +53 | 新增 `moveFile(assistantId, fromPath, toPath, content)`（改路径，目标冲突时返回 `Conflict`）；新增 `getFileFlow(assistantId, path)`（详情页只查单个文件） |
| `data/db/dao/MemoryDAO.kt` | +3 | 新增 `getFileFlow(assistantId, path)` |
| `ui/pages/memory/MemoryFileVM.kt` | +16 / -6 | `state` 改用 `getFileFlow`；`save(newPath, content, onSaved)` 支持路径变更并回调新路径 |

### 3.3 UI（修改）

`ui/pages/memory/MemoryFilePage.kt`（+679 / -112）是本次记忆功能的主要改动：

- **查看页**：
  - 信息卡（最后更新 / 摘要 / 别名合并）整卡点击进入元数据编辑；
  - 正文按条目分块，`LazyColumn` 懒加载；点击任意块进入正文编辑；
  - 删除右上角「编辑」按钮，只保留删除。
- **两组编辑复用同一个页面**（`MemoryEditSection.NONE / METADATA / BODY`）：
  - 元数据编辑：路径（新增对已有文件改路径）、标题、摘要、别名；
  - 正文编辑：条目列表 + 全屏原始文本模式。
- **条目列表**：
  - 点击条目打开底部 sheet 编辑；
  - 右侧拖动手柄（`sh.calvin.reorderable`，长按拖动）排序，松手即时保存；
  - 右侧删除按钮，单条删除需二次确认；
  - 长按条目进入多选，支持全选、多选删除（二次确认）、取消；
  - 顶部「原始文本」切换全屏 `EditText`；「+」新增条目；
  - 标题/段落作为只读块保留，不参与删除/排序。
- **进入性能**：
  - 查看模式不再计算编辑用的 `contentWith` / `toByteArray`；
  - 预览从整段 `MarkdownBlock` 改为按块懒加载纯文本（首屏只渲染可见条目）；
  - VM 只查当前文件，避免进入时加载整个记忆库。
- **保存语义**：条目编辑/删除/排序即时写回；路径变更走 `moveFile` 并导航到新路径。

### 3.4 字符串资源（修改）

| 文件 | 增/删/改 | 内容 |
|---|---|---|
| `app/src/main/res/values/strings.xml` | +44 / -1 | SSH 连接、Termux/Linux 命令、工作区声明、提示词预览、记忆条目等英文文案 |
| `app/src/main/res/values-zh/strings.xml` | +44 / -1 | 对应中文文案 |

---

---

## 5. 2026-11-08 批次

### 5.1 Android 7.0（API 24）兼容

`minSdk` 从 26 降到 24（app、library convention、baselineprofile；search 从 23 升到 24），并启用 core library desugaring（`com.android.tools:desugar_jdk_libs:2.1.5`）。API 26+ 才有的接口改为兼容实现：

| 文件 | 改动 |
|---|---|
| `app/build.gradle.kts`、`build-logic/.../AndroidLibraryConventionPlugin.kt`、`search/build.gradle.kts`、`app/baselineprofile/build.gradle.kts` | minSdk 24；打开 `isCoreLibraryDesugaringEnabled`，加 `desugar-jdk-libs` |
| `workspace/.../SymlinkCompat.kt`（新增） | API 26+ 用 `Files.createSymbolicLink`，24/25 回退 `ln -s` |
| `ToolchainManager.kt` | 符号链接判断/创建改用 `SymlinkCompat` |
| `WorkspaceFileSystem.kt` | 去掉 `java.nio.file`；`walkTopDown` 不跟随符号链接；自带 glob→regex（`*`、`**`、`?`、`[abc]`、`{a,b}`、转义） |
| `WorkspaceDocumentsProvider.kt` | 符号链接判断改用 `canonicalPath` 比较 |
| `BackupManager.kt`、`PendingRestore.kt` | 临时目录改用 `File.createTempFile` + 删除后 `mkdirs`；移动优先 `renameTo`，失败再 copy/delete |
| `AudioFocusController.kt`（新增） | API 26+ `AudioFocusRequest`，24/25 回退 `requestAudioFocus(listener, STREAM_VOICE_CALL, ...)`；`ASR.kt`、`VoiceMode.kt` 统一使用 |
| `AppLogo.kt` | `AdaptiveIconDrawable` 加 API 26 判断 |
| `WorkspaceShellRunner.kt` | 用 `exitValue()` 轮询替代 `waitFor(timeout, unit)`；`destroyForcibly` 加 API 26 判断 |
| `RikkaHubApp.kt`、`SettingWebPage.kt` | 启动前台服务改用 `ContextCompat.startForegroundService` |

### 5.2 助手提示词与对话预设

- `Assistant` 新增 `systemPromptPresets` / `defaultSystemPromptPresetId` 与 `presetMessageGroups` / `defaultPresetMessageGroupId`，以及 `effectiveSystemPrompt()`、`presetMessagesFor()`、`activePresetMessages()` 等辅助函数；没有分组时继续使用旧的 `presetMessages`。
- `ChatRequestFactory` 使用有效系统提示词；助手详情页摘要同步。
- `AssistantPromptPage` 支持提示词预设的切换、重命名、删除、新建和内容编辑，以及预设对话组的管理。
- 新建对话时，如果助手配置了多组预设对话，`ChatPage` 先弹出组选择；`RouteActivity`、`ChatVM`、`ViewModelModule`、`navigateToChatPage` 传递 `presetGroupId`，`ChatService.newConversation` 按组插入消息。
- 助手列表新增导出；`AssistantSerializer` 负责原生助手 JSON 导出/解码（清理本机专属引用，保留提示词、预设、正则和生成参数）；`AssistantImporter` 优先识别原生导出，并支持第三方「对话配置」（`data.systemPresets` / `data.systemPromptPresets`）。
- 中英文字符串同步。

### 5.3 助手配置 AI 工具

- 新增 `LocalToolOption.AssistantConfig`（`assistant_config`，设置页「工具」里默认关闭的开关）。
- `AssistantConfigTools.kt` 提供 `list_assistants` / `get_assistant` / `update_assistant`：
  - 只能读取/修改当前会话之外的助手，当前助手禁止修改；
  - `update_assistant` 的标量字段可选，`system_prompt_presets` / `preset_message_groups` 按 id/title upsert，另有 `replace_*` / `delete_*`；
  - 长提示词或预设对话可传绝对文件路径（`system_prompt_file` / `prompt_file` / `messages_file`），避免工具参数大小限制。
- `LocalTools.getTools` 新增 `currentAssistantId`，`ChatToolFactory` 传入；只有开关开启且存在当前助手时才挂载。

### 5.4 工作区与工具链

- shell 工具的 `overtime` 改为硬超时：调用方显式传入时，到点停止并返回结果，不受全局 `shellAutoStopOnOvertime` 影响（`WorkspaceRepository` 两处）。
- 工具链 su：
  - 注入 `SU_COMMAND`（系统 PATH 探测到的真实 su）与 `SU_ARGUMENTS`，供 termex 的 `su2` / `sudo` 使用；
  - 新增 `$PREFIX/su-shim/su` 直通系统 su，并置于工具链 `bin` 之前，绕过 termex `su` 脚本对含空格 `-c` 参数的字段分割缺陷；
  - 找不到 su 时不创建 shim，行为保持原样。

---

## 6. 本次未包含的改动

以下内容属于构建/本地环境，不进入 Git 工作树，故未列在文件清单中：

- 全局安装 pnpm、`web-ui/node_modules` 与 `web/src/main/resources/static` 的本地构建产物；
- `app/build/outputs/apk/...` 下的 APK 产物。

如果后续把这些改动提交或拆分成多个 commit，建议按「SSH 工作区」「工作区工具与提示词」「记忆结构化编辑」三组拆分，便于向上游提交 PR。

---

## 7. 上游 3.1.2 同步（2026-11-08）

合并 `upstream/master`（`fe5a28f9 chore: bump version to 3.1.2`，共 82 个上游提交），解决 60 个冲突文件。版本号更新为 `3.1.2` / `195`。

### 7.1 已合并的上游改动

- Markdown 渲染迁移到 BetterText：删除 `ui/markdown/MarkdownParser`、`LatexText`、`highlight` 模块，`Markdown.kt` / `MarkdownUtils.kt` 改用 `me.rerere.bettertext.*`。
- 会话消息队列重构为 `ConversationInbox`（`session.inbox`）：`ChatService`、`ConversationSession`、`ConversationSessionManager`、`ChatVM` 改用 inbox；复用上游的后台生成与消息队列逻辑。
- 浮动窗：采用上游 `ChatFloatingContent`、`ChatFloatingWindows`、`ChatFloatingTracker` 与 `FloatingChatUiStateTest`。
- 对话菜单与导出保存文件、历史删除同步收藏、消息概览左滑、顶栏浮动胶囊等 UI 改动。
- 压缩上下文保留消息数恢复为手动输入（上游 e85c1d90）。
- 记忆整理模型设置、媒体提供商独立详情页、联网搜索入口、图片裁剪 Compose、扫码 CameraX + zxing、德语、APK 瘦身、技能目录修复等上游提交随合并进入。
- `terminal` 模块、`material-color-utilities` 源码、`ModelsDevUpdater` 4 小时刷新、`TinyfishSearchService` 的 `purpose` 参数、推荐提供商 STA1N 等。

### 7.2 保留的 fork 定制

- 工作区仍使用 fork 的「Android 原生 + termex 工具链」架构（`WorkspaceManager` / `ToolchainManager` / `SshRunner`），保留 `declared` / `directory` / `toolchainEnabled` 与 `sshHost` / `sshPort` / `sshUsername` / `sshRoot` 字段，数据库版本 33。
- `minSdk 24`、core library desugaring、`SymlinkCompat`、`AudioFocusController`、`WorkspaceFileSystem` 的自有 glob 实现。
- 助手多组提示词 / 预设对话、`assistant_config` 工具、`AssistantSerializer` 导出导入。
- `SU_COMMAND` + `$PREFIX/su-shim` 的 su 修复；shell 显式 `overtime` 硬超时。

### 7.3 上游工作区架构（历史记录，已由第 29 节取代）

> **状态更新（2026-12-01）：本小节记录的是 2026-11-08 合并 3.1.2 时的历史取舍，现已过时。**
> 当时为保住 fork 的「Android 原生 + termex」本机工作区，暂未合并上游 `WorkspaceBackend` + `RootfsInstaller` + `SshWorkspaceBackend` 架构，并删除了这些文件。
> **PR #3 已把 `WorkspaceBackend` + PRoot/Rootfs 重新引入**，fork 现同时支持「本地沙箱（Android 原生）/ Linux(PRoot) / SSH」三类工作区，详见第 29 节。下面保留原文仅作历史说明：

- 上游 3.1.2 的工作区是 `WorkspaceBackend` + `RootfsInstaller` + `SshWorkspaceBackend` / `SshConnectionPool`（含跳板机）架构，当时与 fork 已重构掉的 proot/rootfs 方案不兼容而未合并；后台 shell 后来已在第 8 节用 fork 的 `HostShellRunner` 重新实现。
- **现状**：PRoot 与 `WorkspaceBackend` 已加回（第 29 节）；fork 的 SSH 仍用自有 `SshRunner`（未迁移到上游 `SshConnectionPool`/跳板机）；本地沙箱以新增的 `HostWorkspaceBackend` 并列存在。

### 7.4 合并后验证

- `./gradlew assembleGithubRelease --no-daemon`：**BUILD SUCCESSFUL**（3m 15s），产物为 3.1.2 的 arm64 / x86_64 / universal APK。
- `./gradlew test --no-daemon`：510 个测试，7 个失败，全部是 `androidx.datastore` 在 Windows 临时目录执行 `atomicMoveTo` 失败（`FileStorage.kt:118` / `FileMoves.android.kt:33`），属本机 Windows 测试环境问题，与合并逻辑无关。
- lint：合并后语言资源出现 114 个 `ExtraTranslation`（上游 rootfs 相关 key 在默认 values 被 fork 删除），已从上游默认 values / values-zh 补齐 19 个 key 后消除。
- `.gitignore` 增加 `**/build/`，避免模块构建产物被误提交。

---

## 8. 后台 Shell（2026-11-08）

上游 3.1.2 的后台命令能力依赖其 `WorkspaceBackend`/`WorkspaceBackgroundCommand` 架构，合并时未直接引入。本次按 fork 的「Android 原生 + termex 工具链」重新实现，行为与上游保持一致（仅本地工作区/沙箱支持，SSH 工作区仍前台执行）。

### 8.1 执行层

- `workspace/.../WorkspaceBackgroundCommand.kt`（新增）：后台命令接口与本地实现；stdout/stderr 合并写入工作区 TMPDIR 的日志文件。
- `HostShellRunner.startBackground`：复用前台命令的环境（termex 的 `PATH` / `LD_LIBRARY_PATH` / `PREFIX` / `HOME` / `TMPDIR`）与 shell；`kill()` 复用 `killProcessGroup`，连同孙进程一起结束。
- `WorkspaceManager.startBackgroundCommand` / `startBackgroundCommandIn`、`WorkspaceRepository.startBackgroundCommand` / `startSandboxBackgroundCommand`：本地工作区与沙箱支持；SSH 工作区返回 null。

### 8.2 任务管理

- `BackgroundShellManager`：内存任务表、每会话并发上限、输出增量读取、日志尾部、停止/终止、完成通知事件（Posted / Withdrawn）。
- `BackgroundShellForegroundService`：有任务运行时保持进程在前台，通知栏显示运行数量。
- `ChatService`：监听通知事件并写入/撤回会话 inbox；删除会话时终止该会话的后台任务。
- `ChatVM`：暴露 `backgroundTasks` 与 `stopBackgroundTask`。

### 8.3 工具与界面

- `shell` 新增 `run_in_background` 参数（仅本地且设置开启时暴露）；新增 `shell_output`、`shell_kill` 工具。
- **提示词约束「不要守着后台任务」**：`shell` 的描述、`run_in_background` 参数说明、`shell_output` 描述，以及 `ToolPromptCatalog` 里对应条目的默认文案，都明确要求启动后台任务后不要继续等待或反复轮询，应继续其它工作或直接回复，靠完成通知获取结果。`shell_output` 只在确实需要提前拿输出时使用（例如确认服务已启动）。这样避免模型启动长时间任务后一直空转等待。
- `ShellToolUI` 增加后台态标题/摘要/详情；新增 `ShellOutputToolUI`、`ShellKillToolUI` 并注册到 `ToolUIRegistry`。
- 输入栏恢复后台任务按钮（角标显示运行数量），`BackgroundTasksSheet` 提供任务列表、日志详情和停止操作。

### 8.4 设置项

- `Settings` 新增 `shellBackgroundEnabled`（默认开）、`shellBackgroundMaxRunning`（默认 5）、`shellBackgroundNotify`（默认开）。
- 设置 → 工具 → 「后台命令」卡片（仅 shell 开关开启时显示）：
  - 允许后台运行；
  - 每对话并发上限（1 / 2 / 3 / 5 / 10，行尾显示当前值，点击弹窗选择）；
  - 完成后插入对话提示。

### 8.5 边界

- 后台任务只属于当前会话；删除会话会终止任务。
- 应用进程退出后任务表丢失（内存态）；前台服务降低被系统回收的概率。
- 日志为 stdout/stderr 合并文件，放在工作区 TMPDIR；AI 用 `shell_output` 读取，用户可在任务面板查看末尾。

---

## 9. 对话地图多选（2026-11-08）

上游的对话导出多选只在普通消息列表里实现，概览（对话地图）没有选择状态；顶栏「对话地图」入口还会显式清空多选，导致切换视图后选择丢失。

- `ChatListPreview` 接收 `ChatSelectionState`：
  - 每轮卡片按 `messageNodes` 的 `firstIndex..lastIndex` 映射到节点 id；
  - 多选状态下显示 `TriStateCheckbox`（全选 / 半选 / 未选），点击卡片切换该轮，长按进入多选；
  - 地图底部复用 `ChatSelectionToolbar`，确认后打开 `ChatExportSheet`；
  - 地图根节点加不透明背景，避免与普通列表的工具栏叠加。
- `ChatList` 将同一个 `ChatSelectionState` 传给两个视图；`ChatPage` 的「对话地图」入口不再清空 `selectionState.selecting`，切换界面保留选择。
- 两个界面共用 `selectedItems`（节点 id）：普通列表单独选中的节点会让地图对应轮次显示半选；在地图选中整轮会同步到普通列表。

---

## 10. 长按会话导出（2026-11-08）

- 会话列表长按菜单新增「导出」：`ConversationList` / `ConversationItem` 增加 `onExport` 回调，`ChatDrawer` 维护 `exportTarget`。
- 导出目标从 `ConversationRepository.getConversationById` 重新读取，确保拿到完整会话；`ChatExportSheet` 的 `selectedMessages` 直接传全部 `currentMessage`，不经过多选。
- 导出沿用现有格式面板（Markdown / 图片、包含/展开思考），保存和分享走 SAF（`CreateDocument`）。

---

## 11. 数据备份分项（2026-11-08）

上游备份只有 `DATABASE` / `FILES` 两个粗粒度开关，设置项无法单独选择或恢复。本次把备份拆成「选项 + 资源」两层：界面只暴露四个选项，内部仍按资源精确导出/恢复。

### 11.1 备份选项

| 选项 | 内容 |
|---|---|
| 聊天记录 | 对话、消息、助手分组、收藏、记忆文件与整理进度、用量、翻译历史、媒体生成、托管文件索引 |
| MCP | MCP 服务器与 OAuth 授权状态 |
| 助手 | 助手、助手标签、子代理、快捷消息、模式注入、Lorebook、子代理模型与并发设置 |
| 所有可备份内容 | 以上三项 + 提供商、搜索、语音、媒体生成、界面/网络/WebDAV/S3 设置、工作区、SSH 密钥、附件/技能/字体/生成媒体 |

- `BackupItem`：界面选项；`BackupResource`：实际资源（9 种）。`BackupSelection.effectiveItems` 保证选了 `ALL` 时忽略其它选项，`BackupVM.updateLocalBackupItems` 做同样的归一化。
- 默认值为 `ALL`，即完整备份。
- `BackupItem.containsSecrets` 标记会写入密钥/token 的选项，导出和导入前各弹一次明文提示（本地页面）。

### 11.2 归档格式

| 条目 | 说明 |
|---|---|
| `backup.json` | 格式版本与本次包含的资源列表（`BackupManifest`） |
| `settings.json` | 所选资源拥有的设置字段（键名与 `Settings` 属性一致）+ `launchCount` |
| `rikka_hub.db` | 选「所有可备份内容」时的整库快照，沿用旧版文件名以兼容上游 |
| `tables.db` | 部分选择时的整库快照（新格式，旧版不认识） |
| `upload/` `skills/` `fonts/` `media_creation/` | 文件项 |
| `ssh/` | 工作区项，含 `id_ed25519` 私钥 |

- 数据库导出用 `VACUUM main INTO '<path>'`，随后 `normalize`（完整性校验 + checkpoint + 去 sidecar）。
  **不要用 `ATTACH` 拼只含所选表的库**：requery 的 `execSQL` 不会把 `?` 绑定到 `ATTACH`/`VACUUM` 上，且对新建目标库会报 `SQLITE_CANTOPEN`。
- 导出前会校验快照里确实含有待导出的表，缺失直接报错。

### 11.3 恢复

- 逐项选择「合并」或「覆盖」，默认：聊天记录/助手/所有可备份内容合并，MCP 覆盖。
- 覆盖：`DELETE` 后整表插入；合并：按主键 `ON CONFLICT ... DO UPDATE`，
  **不能用 `INSERT OR REPLACE`**——它会先删行，触发外键 `ON DELETE CASCADE`，把备份里没有的子表数据（如消息）一起删掉。
- 整个分表写入在一个事务里完成，通过 `PendingRestore` 在下次启动、Room 打开之前应用。
- 设置按资源字段合入盘上现有值（`SettingsStore.patchBeforeInitialization`），未备份字段保持现值。

### 11.4 兼容性

| 方向 | 结果 |
|---|---|
| 旧版归档 → 新版 | 兼容：无 `backup.json` 走旧格式分支，整库 + 完整设置 + 附件按所选资源恢复 |
| 新版「所有可备份内容」→ 旧版 | 兼容：完整 `settings.json` + `rikka_hub.db` + 相同附件目录；`backup.json`、`ssh/` 被旧版忽略 |
| 新版「部分选择」→ 旧版 | 不安全：旧版不认识 `tables.db`（数据库不恢复），且会把缺失的设置字段写成默认值 |

- 旧枚举名映射：`DATABASE` → 聊天记录，其余（`FILES` 及上一版九项）→ 所有可备份内容。

### 11.5 其他

- 点击顶部错误提示会把完整报错复制到剪贴板并提示「已复制」（`ui/.../Toaster.kt`，仅 `ToastType.Error`）。
- 导出失败提示改用 `backup_page_backup_failed`，不再误用「恢复失败」。
- 新增测试：
  - `BackupItemSerializerTest`：枚举序列化与旧值兼容、`ALL` 互斥、资源展开；
  - `BackupSettingsFieldsTest`：所有资源的字段并集覆盖 `SETTINGS_FIELDS`，完整 `settings.json` 覆盖全部持久化字段；
  - `BackupTableListTest`：表名清单与 Room schema（`app/schemas/...`）逐表对齐；
  - `BackupManagerTest`（androidTest）：`ALL` 产出 `rikka_hub.db`、部分选择产出 `tables.db`。

### 11.6 已知限制

- `message_fts` / `message_fts_rowid` 不参与恢复：`message_fts` 是 FTS5 虚表，不能按普通表复制。恢复后旧消息无法被全文搜索，需要在恢复后重建索引（尚未实现）。
- 数据库快照始终是整库，部分选择时备份体积与会包含未选资源的表数据（`workspaces` 仅少量行）；恢复时仍只写所选资源的表。

### 11.7 本次改动文件

- 新增：`data/datastore/BackupItem.kt`、`data/datastore/BackupFields.kt`、`data/sync/DatabaseBackupTables.kt`
- 修改：`data/datastore/PreferencesStore.kt`、`data/datastore/Settings.kt`、`data/sync/BackupManager.kt`、`data/sync/DatabaseBackup.kt`、`data/sync/S3Sync.kt`、`data/sync/s3/S3Config.kt`、`data/sync/webdav/WebDavSync.kt`、`ui/components/ui/ConnectedChoiceButtons.kt`、`ui/pages/backup/BackupVM.kt`、`ui/pages/backup/components/BackupComponents.kt`、`ui/pages/backup/tabs/{ImportExportTab,WebDavTab,S3Tab}.kt`、`ui/.../toast/Toaster.kt`、`app/src/androidTest/.../BackupManagerTest.kt`
- 字符串：`app` 与 `ui` 模块共 9 种语言的 `values*/strings.xml`

---

## 12. 渐变背景动画跟随生命周期（2026-11-08）

原先 `MeshGradientBackground` 用 `rememberInfiniteTransition` 驱动四个光斑，没有显式的生命周期控制。

- 改用 4 个 `Animatable` + `LaunchedEffect(resumed)`，`rememberAppLifecycleState()` 到达 `RESUMED` 才推进；
  切到后台或失去焦点时 effect 取消，动画停在当前位置，回前台从该位置继续，不会跳变。
- 每个相位的单圈跨度取 `2π` 的整数倍（p1 20 圈 / 110 秒、p3 10 圈 / 85 秒、p4 10 圈 / 62 秒），
  保证 `sin` / `cos` 在循环衔接处连续。
- 视觉效果与原来一致，只是驱动方式改变。

收益边界：Compose 默认在 Activity `STOPPED` 时会暂停 recomposer 帧；这里用 `RESUMED` 更严格，
进入最近任务、分屏失焦等场景就能停，且行为与 OEM 实现无关。改动只在一个文件，可随时回退。

---

## 13. DeepSeek 官方导出导入（2026-11-10）

新增「从 DeepSeek 导入」：读取 DeepSeek 网页版 *设置 → 数据管理 → 导出数据* 得到的 ZIP，
把其中 `conversations.json` 的对话树还原为 RikkaHub 会话。支持重复导入时识别有变化的对话，
并由用户逐个决定覆盖 / 保留 / 并存。

### 13.1 支持的导出格式

| 条目 | 说明 |
|---|---|
| 文件 | ZIP 内的 `conversations.json`；同包的 `user.json` 只含账号身份，忽略 |
| 会话 | `{ id, title, inserted_at, updated_at, mapping }`，时间为带偏移的 RFC 3339 字符串 |
| 消息树 | `mapping: { nodeKey -> { id, parent, children[], message } }`；`parent`/`children` 引用的是 **key** |
| 消息 | `{ model, inserted_at, fragments[] }`，**没有 `role` 字段**，角色由 fragment 类型推导 |
| 片段 | `REQUEST` / `RESPONSE` / `THINK` / `SEARCH` / `TOOL_SEARCH` / `FILE` / `TOOL_OPEN` / `TOOL_FIND` / `TEMPLATE_RESPONSE` / `TIP` |
| 实测规模 | 10 MB ZIP、解压 42 MB、1946 个会话、15549 个节点；完整解析约 1.1 秒 |

### 13.2 片段映射

| fragment | 归属 | 转换结果 |
|---|---|---|
| `REQUEST` | 用户 | `UIMessagePart.Text` |
| `FILE` | 用户 | `Text("[Attachment] 文件名, N KB (导出包不含文件本体)")` |
| `RESPONSE` / `TEMPLATE_RESPONSE` | 助手 | `Text`；`[citation:N]` 改写为 `[citation,域名](N)` |
| `THINK` | 助手 | `Reasoning`，统一排在正文前 |
| `SEARCH` / `TOOL_SEARCH` | 助手 | `Tool("search_web")`，`output.items = [{id,index,title,url,text:""}]`，可点击引用 |
| `TIP` / `TOOL_OPEN` / `TOOL_FIND` | 助手 | 丢弃并计数：导出没有留下可还原的内容 |

- 一个消息内多个搜索引擎片段的结果按书写顺序合并编号，正文 `[citation:N]` 指向合并后的第 N 条；
  超出范围时保留原文。
- 角色的判定：出现任意助手片段即为 `ASSISTANT`，否则 `USER`。实测不存在同一消息混合用户与助手片段。

### 13.3 分支与时间

- 主链取根节点 `children` 的第一条，沿单子节点一路向下。
- 同一提问下有多条助手回复（用户点过「重新生成」）→ 合并成一个只装回答节点的候选列表，
  可在 App 内左右切换；统计为 `alternativeReplies`。
- 其它分支（编辑提问、某轮之后另起）→ 按链展开后追加到会话末尾，避免静默丢消息；
  统计为 `branchMessages`。RikkaHub 没有通用的分支树结构，只能这样保留内容。
- `Conversation.createAt/updateAt` 取会话的 `inserted_at` / `updated_at`，缺失时回落到节点时间。

### 13.4 变动识别与决策

数据库新增 `conversationentity.source_updated_at`，记录**上次导入时导出文件里该对话的 `updated_at`**。

| 本地 | `source_updated_at` | 判定 |
|---|---|---|
| 不存在 | — | 新增，直接导入 |
| 存在 | 与本次导出的 `updated_at` 相同 | 无变化，跳过 |
| 存在 | 与本次导出的 `updated_at` 不同 | 有变化，交给用户决定 |
| 存在 | 为空（旧版本导入） | 回退比较本地 `update_at` 与导出的 `updated_at`；相同视为无变化 |

- 旧数据判定为无变化时，导入完成后把导出时间补写进 `source_updated_at`（自愈），
  下次导入不再依赖回退比较；本地继续对话不会影响该字段。
- 三种处理：
  - **保留**：不导入文件内容，本地会话保持原样。
  - **覆盖**：先 `deleteConversation`（节点、收藏、FTS 一并清理），再用导出内容重建；本地后加的消息会丢失。
  - **并存**：用 `stableUuid("deepseek:conversation:<id>#copy:<来源时间>")` 生成副本 id，
    标题追加 ` (DeepSeek yyyy-MM-dd)`，原会话保留；副本不参与后续导入匹配。
- 会话 id 用 `UUID.nameUUIDFromBytes("deepseek:conversation:<rawId>")`（UUID v3），
  消息/节点 id 同理，保证跨进程、跨版本稳定。

### 13.5 导入流程与界面

1. 「设置 → 备份与恢复 → 从其他APP导入 → 从DeepSeek导入」（已移到该分组第一项）。
2. 弹出助手选择对话框：列出全部助手，点击只切换高亮，「确认」后才继续（默认选中当前助手，带「当前使用」标识）。
3. 选择文件后先扫描：
   - 没有有变化的对话 → 直接导入并显示结果弹窗；
   - 有有变化的对话 → 启动独立 `DeepSeekImportPreviewActivity`。
4. 预览页（非对话框）：
   - 顶部三个等宽分类按钮：新增 / 有变化 / 无变化，名称在上、数量在下；
     选中项用 `primaryContainer`，未选中项透明背景 + `outlineVariant` 细边框。
   - 搜索框只过滤当前分类。
   - 「全部设为」只在「有变化」栏显示；所有有变化项选择一致时回显选中，否则保持未选中。
   - 有变化项默认不选任何操作；未选完点「开始导入」会切到「有变化」并提示。
   - 右上角信息图标打开说明弹窗（原对话 / 新对话 / 保留 / 覆盖 / 并存）；首次进入自动弹一次
     （SharedPreferences key `deepseek_import_preview_help_shown`）。
5. 结果弹窗：新增 / 已覆盖 / 已并存 / 已保留原对话 / 无变化 / 无法解析；可查看「已保留的对话」列表（支持搜索）。
6. 只有真正写入会话时才提示重启；预览页取消不提示重启（修复了旧实现“进入预览即触发重启提示”的问题）。

### 13.6 数据层

| 文件 | 改动 |
|---|---|
| `data/db/AppDatabase.kt` | 版本 33 → 34，新增 `AutoMigration(from = 33, to = 34)` |
| `data/db/entity/ConversationEntity.kt` | 新增 `@ColumnInfo("source_updated_at") sourceUpdatedAt: Long?` |
| `data/db/dao/ConversationDAO.kt` | 新增 `ConversationImportState(id, sourceUpdatedAt, updateAt)`、`getImportStates(ids)`、`updateSourceUpdatedAt` |
| `data/model/Conversation.kt` | 新增 `sourceUpdatedAt: Long?`，参与可空默认值序列化 |
| `data/repository/ConversationRepository.kt` | 实体双向映射；`getImportStates(ids)`（分批 900）、`backfillSourceUpdatedAt(values)`（单事务）；`ImportState` |
| `app/schemas/.../34.json` | 新增 Room schema 34 |

### 13.7 备份时间按渠道拆分

原先本地导出、WebDAV、S3 共用一个 `BackupReminderConfig.lastBackupTime`，
导致本地备份后 WebDAV / S3 页也显示该时间。

- 新增 `lastWebDavBackupTime`、`lastS3BackupTime`（默认 `0L`）。
- `BackupVM.recordBackupTime(channel)`：本地只更新全局；WebDAV / S3 同时更新各自字段。
- `WebDavTab` / `S3Tab` 改读各自字段，为 0 时显示「无记录」；提醒卡片仍用全局“任意渠道最近一次”。
- 旧数据没有渠道信息，升级后网络页会显示「无记录」，各自成功备份一次后恢复。

### 13.8 助手列表「当前使用」标识

- 抽屉的助手选择列表（`AssistantPickerSheet`）：当前助手行在编辑按钮左侧显示「当前使用」。
- 助手设置页（`AssistantPage`）：当前助手行在右侧操作菜单左边显示「当前使用」。
- 导入的助手选择对话框同样显示该标识，并用 `primaryContainer` 背景区分。

### 13.9 本次改动文件

- 新增：
  - `data/sync/importer/DeepSeekImporter.kt`（扫描、流式解析、决策导入、结果统计）
  - `ui/activity/DeepSeekImportPreviewActivity.kt`（独立预览页 + `DeepSeekImportSession`）
  - `ui/pages/backup/components/BackupAssistantPickerDialog.kt`
  - `ui/pages/backup/components/DeepSeekImportResultDialog.kt`
  - `app/src/test/java/.../DeepSeekImporterTest.kt`
  - `app/schemas/me.rerere.rikkahub.data.db.AppDatabase/34.json`
- 修改：
  - `data/db/AppDatabase.kt`、`data/db/entity/ConversationEntity.kt`、`data/db/dao/ConversationDAO.kt`
  - `data/model/Conversation.kt`、`data/repository/ConversationRepository.kt`
  - `data/datastore/Settings.kt`（`BackupReminderConfig`）
  - `ui/pages/backup/BackupVM.kt`
  - `ui/pages/backup/tabs/ImportExportTab.kt`、`ui/pages/backup/tabs/WebDavTab.kt`、`ui/pages/backup/tabs/S3Tab.kt`
  - `ui/components/ai/AssistantPicker.kt`、`ui/pages/assistant/AssistantPage.kt`
  - `app/src/main/AndroidManifest.xml`（注册预览 Activity）
  - `app/src/main/res/values/strings.xml`、`values-zh/strings.xml`

### 13.10 测试

`DeepSeekImporterTest`（8 个用例）：

- fragment → 角色 / 文本 / Reasoning / 搜索工具 / 引用改写 / 附件占位；
- 重新生成的多个回答合并为同一节点的候选；
- 编辑提问的分支保留为尾部节点；
- 时间解析与稳定 id（重复导入同一文件得到相同会话 id）；
- 无法解析的会话跳过而不中断整次导入；
- 顶层不是数组时抛出 `IllegalArgumentException`；
- 已存在会话按决策执行，`source_updated_at` 正确写入；
- `scan` 只读取 id / 标题 / 更新时间。

### 13.11 已知限制

- 官方导出不标记「当前分支」，主链按 `children` 书写顺序取第一条，存在多叶子时只能启发式选择。
- 导出包不含附件二进制，`FILE` 只保留占位文本；`TOOL_OPEN` / `TIP` 无法还原。
- 旧版本导入的会话没有 `source_updated_at`，首次导入会按本地 `update_at` 回退判断，
  本地改过的对话会进入「有变化」；导入一次完成补写后恢复精确判定。
- 判断依据是会话级 `updated_at`。DeepSeek 在置顶、重命名时也会刷新它，可能出现“内容没变但被列为有变化”的误报；
  这类条目选择保留即可，不会丢数据。

---

## 14. 其他助手的记忆工具（2026-11-11）

在现有的「修改其他助手」工具组里新增记忆管理能力，复用同一个 `AssistantConfig` 开关，不引入新的设置项。

### 14.1 工具清单

| 工具 | 作用 |
|---|---|
| `list_assistant_memories` | 列出目标助手的记忆文件：`path`、`title`、`description`、`version`、`updated_at`、`size_bytes` |
| `read_assistant_memory` | 按路径批量读取（单次最多 20 个），返回 `content` 与 `version`，不存在的路径放入 `not_found` |
| `write_assistant_memory` | 新建或整体覆盖单个文件；支持 `content` 或 `content_file`（绝对路径，UTF-8，≤1 MiB）；`if_version` 支持 `"new"` / 读取到的版本 |
| `delete_assistant_memory` | 删除单个文件，可带 `if_version` 防止误删已变化的文件 |
| `import_assistant_memory` | 从本地绝对路径导入：单个 `.md` 文件，或目录（最多 3 层、200 个文件，保留相对路径）；`overwrite` 默认 `false`（跳过已存在），`true` 时覆盖 |

### 14.2 目标解析与安全限制

- 目标助手按 id 或精确名称匹配（复用 `resolveAssistant`）。
- 以下情况直接拒绝，返回 `CANNOT_MODIFY_SELF`：
  - 目标就是当前对话的助手；
  - 目标使用全局记忆且当前助手也使用全局记忆（实际是同一个记忆库）。
- 所有写入走 `MemoryRepository`，因此保留原有的路径规范（必须以 `.md` 结尾、不允许隐藏目录、最长 128 字符）与 48 KiB 单文件上限。
- `import_assistant_memory` 读取的路径必须绝对、可读；目录扫描跳过隐藏文件，超过数量上限时提示导入子目录。
- 导入结果分三类返回：`imported`、`skipped`（已存在）、`failed`（读取失败或写入被拒绝，附原因）。

### 14.3 改动文件

| 文件 | 改动 |
|---|---|
| `data/ai/tools/local/AssistantConfigTools.kt` | `buildAssistantConfigTools` 增加 `memoryRepository` 参数；新增 5 个记忆工具与目标解析、路径收集辅助函数 |
| `data/ai/tools/local/LocalTools.kt` | 构造注入 `MemoryRepository`，`AssistantConfig` 分支传入 |
| `di/AppModule.kt` | `LocalTools` 构造参数增加一个依赖 |

### 14.4 说明

- 没有新增 `LocalToolOption`，沿用「修改其他助手」开关；关闭该开关时这些记忆工具也不会挂载。
- 工具只操作记忆库（Markdown 文件），不暴露模型、MCP、工作区等本机配置。
- 文件路径读取沿用提示词工具的做法，仅限 App 进程可读的绝对路径；Android 分区限制仍然存在。

---

## 15. 上游 3.2.0 同步（2026-11-11）

合并 `upstream/3.2.0`（`90269e39`，22 个提交、83 个文件 `+3623 / -364`），17 个文件冲突。3.2.0 没有数据库改动（Room 仍为 34），也没有工作区架构改动。

### 15.1 直接合入

- `ai`：Claude thinking 块签名 / redacted 回传、Mistral 推理模型多轮 422、`AgentHooks.shouldPause` 与 `Paused` 结束原因。
- 网络：新增 `network_security_config.xml`，在系统 CA 之外信任用户安装的 CA。
- 提供商：内置 STA1N、默认提供商全部开启、可用模型面板手动刷新。
- 设置页通知权限卡片（`LocalNetworkPermissionCard.kt` 重命名为 `PermissionCards.kt`，旧函数名保留）。
- 快捷消息短按追加 / 长按替换、Web 端 token 统计、调试页 500k token 对话、README 与翻译补全。
- 后台 shell 前台服务类型 `dataSync` → `specialUse`（fork 的 `BackgroundShellForegroundService` 与上游同源，直接命中）。

### 15.2 Phone Use（新功能）

> 该功能永远不会纳入修改范围，除了从上游按例同步的情况。兼容性完全由上游决定；本节的记录只是说明本次同步合入了什么，不代表 fork 会在此之上做适配。

- 工具（`PhoneUseTool`）、`PhoneUseManager`、工具 UI 在 `main` 源集；无障碍服务与手势指示器放在新增的 `app/src/github` 源集，Play 版不声明该服务。
- `LocalToolOption.PhoneUse`；`LocalTools` 构造新增 `PhoneUseManager`、`FilesManager`，`AppModule` 同步注入。
- 助手本地工具页：fork 的本地工具是全局 `Settings.localTools`，上游写的 `assistant.localTools` 改为 `enabledTools`。
- 开启 Switch 前要求悬浮窗；无障碍服务未开时跳到系统设置，开关照常打开。运行时由 `PhoneUseManager.isSupported`（`!IS_PLAY_STORE && SDK >= 30`）拦截。

### 15.3 自动压缩

- 设置字段 `enableAutoCompress` / `autoCompressThreshold` 已归类到 `BackupSettingsFields` 的 `SETTINGS` 资源，保证 `BackupSettingsFieldsTest` 的字段覆盖。
- `ChatService` 合入 `ReplyTarget`、`launchAutoCompressIfNeeded`、`compressMidTurn`、`insertCompressionCheckpoint`，保留 fork 的 shell 硬超时、子代理免审批、`ConversationInbox`。
- `AgentLoop`：fork 的 terminal 工具立即 `Completed` 与上游的 `toolsExecuted` / `shouldPause` 并存。
- `ChatVM` 同时保留 `backgroundTasks` 与 `sessionActivity`；`ChatList` 保留 `pathOpenEnabled` 并新增 `compressing`。

### 15.4 对话地图

`ChatListPreview` 手工合并：保留 fork 的多选 / 导出 / 背景，采用上游的固定搜索栏布局与 `produceState` + `conflate` 的后台计算，列表 key 改用 `PreviewRound.id`。

### 15.5 文档

README / README_ZH_CN / README_ZH_TW 补 Phone Use 一行；中文 README 继续使用 fork 的工作区描述，不采用上游的 proot 说法。

### 15.6 验证

按当次要求未执行编译与测试，合入后需要重新构建并跑 `./gradlew test`。

---

## 16. Skills 导入与导出（2026-11-13）

### 16.1 GitHub 导入改用 Git Trees API

`SkillsVM.importSkillFromGitHub` 不再逐目录调用 Contents API，改为参考 Chatbox 的做法：

- `GET /repos/{owner}/{repo}/git/trees/{ref}?recursive=1` 一次拿到整棵树（默认 `HEAD`，支持 URL 里的 `tree/{branch}/{sub/path}`）；
- 找出任意深度的 `SKILL.md`，一个技能 = 一个父目录，支持一次导入多个技能（上限 100 个）；
- 文件内容走 `raw.githubusercontent.com`，不消耗 GitHub API 配额；
- 树被截断、为空或接口失败时回退到旧的 Contents API，只导入根目录的 `SKILL.md`；
- 单文件上限 10 MiB、单技能最多 2000 个文件；格式不完整的技能跳过，不影响同仓库其他技能。

### 16.2 `view_skill` 支持读取图片

> 工具名从 `use_skill` 改为 `view_skill`（对齐 Open WebUI 的命名）；旧对话、旧工具提示词覆盖和子代理白名单里的 `use_skill` 会自动映射到新名。

`view_skill` 的 `path` 参数现在按扩展名区分：

- `png` / `jpg` / `jpeg` / `webp` / `gif` 返回 `UIMessagePart.Image("file://...")`，交给模型内置识图能力；是否支持由模型决定，本地不做判断；
- 其他文件仍按 UTF-8 文本返回。

### 16.3 新增 `export_skill` 工具（始终挂载，无独立开关）

- 把技能目录（或其中 `path` 指定的文件/子目录）复制到本地工作区；没有声明本地工作区时使用 sandbox；
- 默认目标 `skills/<skill-name>/`，可用 `destination` 指定工作区内的其他目录；
- `overwrite` 默认 false，已存在的文件跳过；目标路径做 canonical 校验，禁止逃出工作区；
- 只要助手的 skills 工具组挂载且存在可用技能，这个工具就存在，不新增设置项。

### 16.4 默认提示词

- `SkillsTools` 的 system prompt 说明 `view_skill` 可读文本/图片，以及 `export_skill` 用于执行脚本/处理二进制；
- `WorkspacePrompt` 默认模板新增对应两行，并带上 `{{skills_dir}}` 占位符，使 SSH 远程段按既有 `dropLinesWith` 逻辑删除这些行。

### 16.5 验证

按当次要求未执行编译。

---

## 17. 工具提示词编辑（2026-11-13）

- 设置页在「工具」后面新增「工具提示词」，按分类进入，分类内再选工具，不把所有编辑框堆在一页：
  - 工作区提示词（复用现有 `SettingWorkspacePromptPage`）
  - 技能：`view_skill`、`export_skill`
  - 记忆：`memory_read` / `memory_write` / `memory_str_replace` / `memory_append` / `memory_delete` / `memory_list`
  - 搜索：`search_web`、`scrape_web`
  - 对话检索：`recent_chats`、`conversation_search`、`conversation_read`
  - 本地工具：时间、剪贴板、TTS、屏幕时间、日历、图表、`ask_user`
  - 工作区工具：`read_file` / `write_file` / `edit_file` / `shell` / `shell_output` / `shell_kill`（`ssh_*` 复用同名基础工具的覆盖）
  - 助手配置：`list_assistants` / `get_assistant` / `update_assistant` 及其他助手记忆工具
- 存储：`Settings.toolDescriptionOverrides` / `toolSystemPromptOverrides`（工具名 → 文本），空文本表示使用内置默认；已纳入备份的 SETTINGS 字段。
- 应用：`ChatToolFactory` 在返回工具列表前统一替换 `description` / `systemPrompt`，不改各工具构建函数。
- 设置 → 扩展管理里的「提示词」改名为「提示词注入」。
- 未开放：子代理（`task`/`fleet` 的描述会动态列出当前启用的子代理，覆盖会丢列表；子代理自身提示词在子代理配置里）、MCP（描述由服务端提供）、Phone Use（跟随上游）。
- 编辑页：默认值直接预填并可编辑；右上角保存（无二次确认）与重置（二次确认）；未保存退出时弹窗询问保存还是丢弃，丢弃后直接返回上一级。
- 工作区工具默认值用 `{workspace_root}`、本地时间类工具用 `{timezone}` 占位符展示；保存覆盖后按用户文本原样注入，占位符不会自动替换。

---

## 18. 上游 3.3.0 同步分析（2026-11-17）

> 本次只完成调查与分类，**尚未合并代码**。冲突次数以 `3.2.0..HEAD` 的已提交历史统计，工作树里尚未提交的改动另计。

上游 `3.3.0`（`eb33917e chore: bump version to 3.3.0`）相对 `3.2.0` 共 19 个提交、90 个文件 `+5917 / -401`；版本号 3.3.0 / 197，minSdk 仍是 26（fork 为 24）。

数据库是本次最大的冲突点：

| | fork | 上游 3.3.0 |
|---|---|---|
| Room 版本 | 34 | 34 |
| 32 → 33 | fork 的工作区字段（`declared` / `directory` / `toolchain*` / SSH 字段） | `message_node` 复合索引 `(conversation_id, node_index)` |
| 33 → 34 | AutoMigration：`conversation.source_updated_at`（DeepSeek 导入） | AutoMigration：工作区 `storage_mounts` / `ssh_config` |
| 34 schema identityHash | `df49b7df...` | `4c94f9b4...` |

两边版本号相同但 schema 不同，不能把上游 `34.json` / `Migration_32_33` 直接拷进来。

### 18.1 可直接纳入（冲突低）

| 上游提交 | 内容 | 备注 |
|---|---|---|
| `3adeba47` | 请求体日志只在 debug 构建打印 | ai 模块；本地无改动 |
| `2898c3de`、`d3f128f3`、`14d60e44` | Gemini 单独下发的 thoughtSignature part 兼容 + trace 回放测试 | `GoogleProvider` / `GoogleStreamDecoder` 本地无改动；`ChatMessageCot.kt` 本地改过 1 次，约 3 行小适配 |
| `90ef90b7` | Vertex 服务账号支持 Interactions API | `ProviderSetting` / `GoogleProvider` / `InteractionsAPI` / `ProviderConfigure` 本地无改动 |
| `a75f3f9c` | Provider 测试连接弹窗点击模型搜索框后自动关闭 | `ProviderConnectionTester` / `SettingProviderDetailPage` 本地无改动，可整文件取上游 |
| `f361bbc1` | DeepSeek 语音合成与语音识别 | speech 模块、`SettingSpeechPage`、ASR/TTS 配置组件本地无改动；`ui/hooks/ASR.kt` 本地改过 1 次（AudioFocus / API 24），需保留 |
| `7677f649`、`64452581`、`b10c1685` | Phone Use 后台亮屏、截图位图回收、微信禁操作 | 按 fork 政策整块接受；相关文件本地无改动 |
| `66149047` | 自动压缩上下文默认开启 | `Settings.enableAutoCompress` 默认值 false → true；`Settings.kt` 本地改过 9 次，单行手工改，并同步测试断言 |
| `90269e39` | README 功能列表 | 可同步；fork README 的工作区描述保留 |
| `eb33917e` | 版本号 3.3.0 / 197 | 按 fork 发布策略决定 |

### 18.2 需要额外适配

1. **`c1c3c4d1` message_node 复合索引**
   - 上游把它放在 `Migration_32_33`；fork 的 32→33 已被工作区字段占用，不能改。
   - 新建 `Migration_34_35`：创建 `index_message_node_conversation_id_node_index (conversation_id, node_index)`，删除 `index_message_node_conversation_id`。
   - 同步 `MessageNodeEntity` 索引、`AppDatabase.version = 35`、生成 `35.json`；保留 fork 的 33/34 schema。
   - 不要合并上游 `34.json`（字段和 identityHash 都不同）。

2. **`cfb7d961` 助手回复按段落拆分气泡**
   - `MarkdownParagraphs.kt` 与测试可直接新增。
   - `ChatMessage.kt` 本地改过 2 次（路径链接、工具/气泡渲染），只移植“开启分段后按段落生成多个 `ChatMessageBubble`”的分支，保留 fork 的其余逻辑。
   - `DisplaySetting` 新增 `splitAssistantBubbleByParagraph`（`Settings.kt` 本地改过 9 次，注意与现有字段合并）。
   - `SettingPreferencesUIPage` 本地无改动，可直接加上游设置项。
   - 流式生成时只有最后一段使用 `streaming = true`。

3. **`27976e4d` 安全模式清除超大设置**
   - `SafeModeActivity` 本地无改动，UI 可直接取上游。
   - `PreferencesStore` 本地改过 8 次、`SettingsFields` 改过 7 次：需要机械合入 `largeStoredFieldsFlow(minChars)`、`resetStoredField(keyName)`、`SettingsField.reset(settings)`，并确认 fork 的 `SETTINGS_FIELDS` / `MISSING_KEY_DEFAULTS` 覆盖所有字段。
   - 新增文案上游暂为硬编码英文，可按 fork 的 i18n 规范补 key。

4. **`8e2afbd3` 后台任务详情长命令滚动**
   - `BackgroundTasksSheet.kt` 本地改过 1 次（fork 的后台 shell 与上游同源），手工移植 `BoxWithConstraints` + 命令区最高一半高度 + 内部滚动。

5. **`f361bbc1` 的 `ui/hooks/ASR.kt`**
   - 上游新增 DeepSeek ASR 分支；fork 在该文件保留 `AudioFocusController` / API 24 兼容，需要逐段合并。

6. **字符串资源**
   - 上游 3.3.0 在全部语言新增/修改约 27 个 key；fork 的 `strings.xml` 有 23 个本地提交。
   - 用 `tools/i18n` 按 key 合并，不要整文件覆盖；新增文案需补齐 fork 支持的语言目录。

### 18.3 不建议直接纳入

1. **`fab0c077` 本地工作区挂载共享存储**
   - 依赖上游的 PRoot + Rootfs + `WorkspaceBackend` + bind mount：新增 `WorkspaceStorageMount`、`WorkspaceEntity.storage_mounts` / `ssh_config`、`WorkspaceStorageMountCard`，`WorkspaceManager` / `WorkspaceRepository` / `LocalWorkspaceBackend` 大改，github 源集声明 `MANAGE_EXTERNAL_STORAGE`。
   - fork 的工作区已重构为 Android 原生 + termex，`WorkspaceManager` 的目录、HOME/TMP、SSH 字段与上游完全不同，直接合并会破坏工作区功能。
   - 如需要该能力，应基于 fork 架构另做设计（例如把外部目录作为工作目录或额外可读写根），不要引入 Rootfs 挂载表。

2. **`f93764e6` DeepSeek 当前分支导入**
   - 上游新增独立 `DeepSeekImporter.kt`，只沿 `current_message_id` 的祖先链导入当前分支。
   - fork 已有自己的 `DeepSeekImporter`（分支展开、变动识别、独立预览页、覆盖/保留/并存），语义和数据结构都不同，不能替换。
   - 可选后续增强：在 fork 的预览页增加“只导入当前分支”选项，复用上游 `currentBranch` 的思路。

3. **上游 34 schema / `Migration_32_33`**
   - 与 fork 的迁移链、字段、identityHash 冲突；已安装用户会触发 Room 校验失败，不能直接使用（见 18.4）。

### 18.4 数据库迁移建议

- 保留 fork 的 `Migration_32_33`（工作区字段）与 `AutoMigration(33,34)`（`source_updated_at`）。
- 只把 message_node 索引作为新的 `Migration_34_35` 引入；版本号升到 35，生成 `app/schemas/.../35.json`。
- 若以后引入共享存储等其他字段，另起 `Migration_35_36`，不要和索引迁移混在一起。
- 验证两条路径：已有 34 库升级到 35；全新安装直接建 35。

### 18.5 建议合并顺序

1. ai（Gemini / Vertex / RequestLog）+ ProviderConnectionTester。
2. speech（DeepSeek TTS / ASR）+ SafeMode + 自动压缩默认值。
3. Phone Use（按政策整块接受）。
4. message_node 索引迁移（34 → 35）。
5. 段落气泡（`MarkdownParagraphs` + `ChatMessage` + `DisplaySetting` + 设置页 + 字符串）。
6. 暂不做：工作区共享存储、上游 DeepSeek 导入替换。

验证：`./gradlew test`（Windows 上 Datastore 测试的既有失败除外）、`./gradlew assembleGithubRelease`、旧库升级、全新安装、Phone Use 在 Android 11+ 的行为、fork `minSdk 24` 下新代码的 API 检查。

### 18.6 结论

- 约一半上游改动（ai、speech、Provider、SafeMode、Phone Use、自动压缩）可以低冲突纳入。
- 段落气泡需要改 `ChatMessage` / `Settings` / 字符串，属于中等适配。
- message_node 索引必须新开迁移，不能复用上游 34 迁移。
- 工作区共享存储和 DeepSeek 导入实现与 fork 架构/既有功能冲突，暂不纳入。
- 下一步可按 18.5 的顺序继续合并，每批单独验证。

### 18.7 本次已纳入（2026-11-17 第一批）

已直接取 `3.3.0` 版本或手工合并以下无冲突改动：

- **ai**：`RequestLog`、Claude/OpenAI/Gemini 的调试日志条件打印、Gemini thoughtSignature、Vertex Interactions API、`ai/build.gradle.kts` 的 `buildConfig`。
- **Provider**：`ProviderConnectionTester` 重构、`SettingProviderDetailPage` 的弹窗修复、`ProviderConfigure` 的 Vertex 服务账号配置。
- **Phone Use**：`ChatFloatingWindows` 亮屏、`PhoneUseAccessibilityService` 位图回收、`PhoneUseTool` 微信禁操作。
- **Speech**：DeepSeek TTS/ASR（`ASRProviderSetting`、`TTSProviderSetting`、`Wav`、`DeepSeekASRController`、`DeepSeekTTSProvider`、`MiMoASRController`、`TTSManager`、设置页与配置组件）；`ui/hooks/ASR.kt` 手工补 DeepSeek 分支，保留 AudioFocus/API 24 逻辑。
- **自动压缩**：`Settings.enableAutoCompress` 默认值改为 `true`，`SettingsFieldsTest` 样本同步。
- **Gemini 空文本**：`ChatMessageCot` 忽略只带 thoughtSignature 的空文本，不打断思考块。
- 顺手修复 `SettingsFieldsTest` 对既有 `toolNameDisplay` 字段的期望（样本值和 `STORED_KEYS`），这是本 fork 之前新增设置项遗留的测试缺口。

**未纳入**：段落气泡、SafeMode、`message_node` 索引、工作区共享存储、README/版本号。DeepSeek 导入并未直接替换为上游版本，而是以 App 导出解析为基础重新适配，见第 19 节。

验证：`:app:compileGithubReleaseKotlin` BUILD SUCCESSFUL；`SettingsFieldsTest` 与 `PathLinkifyTest` 共 24 个用例通过。

---

## 19. DeepSeek 导入切换为 App 导出（2026-11-17）

### 19.1 背景

上游 3.3.0 新增的 `DeepSeekImporter` 面向 **DeepSeek App 端导出**：

```
manifest.json                 {"export_format_version":3}
chat_session_index.json       会话摘要列表
chat_sessions/<id>.json       messages 通过 parent_id 组成分支树
chat_sessions/<id>_files/     附件
```

fork 之前的实现面向网页版导出的 `conversations.json`，只支持网页版格式。现改为以 App 导出为主，同时保留 fork 原有的预览、覆盖/保留/并存、分支展开和稳定 id。

### 19.2 新实现

`app/.../data/sync/importer/DeepSeekImporter.kt`（主源集）：

- 校验 `manifest.json` 存在且 `export_format_version >= 3`；缺失或版本过低抛 `DeepSeekAppExportException`。
- `scan` 优先读 `chat_session_index.json`，没有 index 时回退逐个读会话元信息；预览不解析消息、不保存附件。
- 以 `message.id` + `parent_id` 构建树，`current_message_id` 回溯出主链。
- 同一父节点下的多条 ASSISTANT 回复合并为 `MessageNode` 候选列表，`selectIndex` 指向当前分支。
- 主链之外的分支继续展开追加，统计 `branchMessages`。
- fragment 映射：`THINK`、`FILE`、`TOOL_SEARCH/OPEN/IMAGE_SEARCH/FIND`、`REQUEST/RESPONSE/CONTENT_RISK/PARTIAL_FILE_READ/TEMPLATE_RESPONSE/TIP`。
- 附件按 `export_path` 从 ZIP 读取，通过 `saveAttachment` 存入上传目录；缺失时保留文件名占位。
- 沿用 fork 的稳定 id：`deepseek:conversation:<sessionId>`、`deepseek:node:<sessionId>:<messageId>`、`deepseek:branch:<sessionId>:<messageId>`。

共享数据模型提取到 `DeepSeekImportModels.kt`（`DeepSeekImportResult`、`DeepSeekConversationSummary`、`DeepSeekImportDecision`、`DeepSeekImportAction`、`DeepSeekAttachment`、异常）。

### 19.3 网页版实现保留但不编译

- 旧 `DeepSeekImporter.kt` 移到 `app/src/legacy/java/.../DeepSeekImporterWeb.kt`。
- 旧测试移到 `app/src/legacy/test/.../DeepSeekImporterWebTest.kt`。
- `app/src/legacy` 不在 Android Gradle 默认 sourceSets 中，因此保留代码供参考，不参与编译，也不会进入 APK。

### 19.4 UI/错误提示

- `BackupVM` 构造新增 `Application`，附件保存改用 `FilesManager.saveUploadFromBytes`。
- `ImportExportTab` 捕获 `DeepSeekAppExportException`，提示「请确保导出的 zip 来源于 DeepSeek App，网页版导出不受支持。」
- 新增字符串 `backup_page_import_deepseek_app_only`、`backup_page_import_deepseek_missing_attachment`。
- 预览页、覆盖/保留/并存流程不变。

### 19.5 真机问题与修复

导入 App 导出时曾报 `String index out of range: -24`，Logcat 堆栈定位到：

```
java.net.DefaultFileNameMap.getContentTypeFor
java.net.URLConnection.guessContentTypeFromName
DeepSeekImporter.parseMessage
```

Android 的 `URLConnection.guessContentTypeFromName` 对少数附件文件名会抛 `StringIndexOutOfBoundsException`。已改为 `runCatching` 包住，并按常见扩展名兜底；单个附件保存失败也只保留占位文本，不再中断整次导入。

### 19.6 验证

- 新增 `DeepSeekImporterTest`（5 个用例）：manifest 缺失/版本过低、index 扫描、当前分支 + 候选回复 + 分支展开、附件与缺失占位。
- `:app:testGithubDebugUnitTest --tests "...DeepSeekImporterTest"` BUILD SUCCESSFUL。
- `:app:compileGithubReleaseKotlin`、`assembleGithubRelease` BUILD SUCCESSFUL。
- 真机导入 `deepseek_data-2026-11-17.zip` 成功：1989 个会话中新增 176、无变化 1813、有变化 0；没有预览决策是因为来源时间全部一致。

---

## 20. 上游 3.3.0 当前同步状态（2026-11-17）

### 20.1 已合入

- ai：Gemini thoughtSignature、Vertex Interactions API、请求体日志仅 debug、相关 trace 依赖。
- Provider：测试连接弹窗修复、`ProviderConnectionTester` 重构。
- Phone Use：后台亮屏、截图位图回收、微信禁操作（按 fork 政策整块接受）。
- Speech：DeepSeek TTS / ASR 及设置页适配。
- 自动压缩默认开启。
- DeepSeek 导入切换为 App 导出解析，保留预览/覆盖/保留/并存、分支展开、候选回复、附件与稳定 id。
- 网页版 DeepSeek 导入实现与测试移到 `app/src/legacy`，保留但不参与编译。
- 真机导入大包验证通过；`String index out of range` 已定位为 `URLConnection.guessContentTypeFromName` 的 Android 异常并修复。

### 20.2 尚未适配的上游 3.3.0 项目

| 项目 | 上游提交 | 当前状态 | 原因 / 下一步 |
|---|---|---|---|
| 助手回复按段落拆分气泡 | `cfb7d961` | 已合入（第 21 节） | 新增 `MarkdownParagraphs` 与单测，`ChatMessage` 只替换助手气泡渲染分支，展示设置里新增「按段落拆分气泡」开关 |
| 安全模式清除超大设置 | `27976e4d` | 已合入（第 21 节） | 按 fork 的字段表机械合入 `largeStoredFieldsFlow`、`resetStoredField`、`SettingsField.reset`；`SafeModeActivity` 取上游 UI，文案改为字符串资源 |
| `message_node` 复合索引 | `c1c3c4d1` | 已合入（第 21 节） | 新开 `Migration_34_35`，`MessageNodeEntity`、`AppDatabase.version = 35`、生成 `35.json`，并补 `Migration_34_35_Test`；保留 fork 的 33/34 schema |
| 本地工作区挂载共享存储 | `fab0c077` | 不纳入 | 依赖上游 PRoot/Rootfs + `WorkspaceBackend` + bind mount，与 fork 的 Android 原生 + termex 工作区架构不兼容；如需要应在 fork 架构上重做 |
| 上游 DeepSeek 当前分支导入实现 | `f93764e6` | 不直接替换 | fork 已按 App 导出格式重新适配（第 19 节），保留自己的预览/覆盖/并存和分支展开；上游的 `currentBranch` 只导当前分支，不能直接替换 |
| 上游 33/34 schema 与 `Migration_32_33` | `fab0c077`、`c1c3c4d1` | 不能使用 | 与 fork 的迁移链、Workspace 字段和 identityHash 冲突，直接使用会让已安装用户的 Room 校验失败 |
| github 源集 `MANAGE_EXTERNAL_STORAGE` 与共享存储提示词 | `fab0c077` | 未采用 | 随工作区共享存储功能一起暂不纳入 |
| 版本号与 README 功能列表 | `eb33917e`、`90269e39` | 已更新（第 21 节） | 版本号升到 3.3.0 / 197；README 补 SillyTavern 角色卡导入，暗色模式与多模态输入按 fork 现状保留 |
| 上游新增的 Gemini trace / DeepSeek 导入测试 | `d3f128f3`、`14d60e44`、`f93764e6` | 场景已覆盖，录制资源未移植 | 混用本地函数与 Google Search 的签名保留由 `GoogleToolCombinationTest` 覆盖；上游录制 trace 与 `GoogleThoughtSignaturePartTest` 未移植（第 21.4 节） |
| 上游 SafeMode 新增文案本地化 | `27976e4d` | 已处理（第 21 节） | 新增 `safe_mode_large_fields_*` / `safe_mode_clear*` 键，8 个语言目录全部补齐；「取消」复用现有 `cancel` |

---

## 21. 上游 3.3.0 剩余适配（2026-11-17 第二批）

第 20.2 节里剩余的三项代码适配与 SafeMode 文案本地化已完成，仍保留的「不纳入」项见 21.4。

### 21.1 `message_node` 复合索引（`c1c3c4d1`）

- `MessageNodeEntity` 的索引改为 `Index("conversation_id", "node_index")`。
- 新增手写 `Migration_34_35`：建 `index_message_node_conversation_id_node_index`、删 `index_message_node_conversation_id`，不动表数据（非唯一索引，重复 `node_index` 不影响迁移）。
- `AppDatabase.version = 35`，`Migration_34_35` 注册在 `AppDatabaseFactory.addMigrations`；`AutoMigration(33, 34)` 保持原样。
- 由 KSP 生成 `app/schemas/.../35.json`（version 35，identityHash `fb921f9c...`），没有采用上游 `33.json` / `34.json`。
- 新增 `Migration_34_35_Test`（androidTest）：顺序分页命中新索引且无 `TEMP B-TREE`；同一会话重复 `node_index` 迁移后可完整分页。

### 21.2 助手回复按段落拆分气泡（`cfb7d961`）

- 新增 `ui/components/message/MarkdownParagraphs.kt`：空行拆段，代码块、`$$` / `\[` 公式块内不拆，列表项的缩进续行归回上一段；配 8 个单测。
- `ChatMessage`：只替换「助手气泡」分支，按段落生成多个 `ChatMessageBubble`，仅最后一段 `streaming = true`；fork 的 `onOpenPath`、`SelectableContent`、路径链接等逻辑保留。消息本身仍是一条，复制 / 分支 / 导出不受影响。
- `DisplaySetting.splitAssistantBubbleByParagraph`（默认 `false`），`SettingPreferencesUIPage` 在开启助手气泡后显示该开关。
- 8 个语言目录补齐 `setting_display_page_split_assistant_bubble_*`。

### 21.3 安全模式清除超大设置（`27976e4d`）

- `SettingsStore.largeStoredFieldsFlow(minChars)` 直接看盘上原始字符串长度；`resetStoredField(keyName)` 走 `update`，内存与盘同时清理，避免启动后第一次写入又把超大值写回去。
- `SettingsField.reset(settings)` 回落到 `MISSING_KEY_DEFAULTS`（如未选模型仍指向内置自动模型）；认不出的 key 不做任何事。
- `SafeModeActivity` 取上游 UI：列出 ≥500 万字符的字段、二次确认清除、清除时禁用按钮；「进入应用」改主按钮并排在第一位，「切换助手」改描边按钮；说明文案去掉「可以切换助手解决问题」。
- 文案改为字符串资源 `safe_mode_large_fields_title` / `safe_mode_large_fields_chars` / `safe_mode_clear` / `safe_mode_clear_title` / `safe_mode_clear_message`，8 个语言目录全部补齐（不再保留上游的硬编码英文）。
- `SettingsStoreTest` 增加「清除超大字段后盘上变小、其他字段保留」用例。

### 21.4 仍未纳入

| 项目 | 原因 |
|---|---|
| 本地工作区挂载共享存储（`fab0c077`） | 依赖上游 PRoot/Rootfs + bind mount，与 fork 的 Android 原生 + termex 工作区架构不兼容，需在 fork 架构上重做 |
| github 源集 `MANAGE_EXTERNAL_STORAGE` | 随共享存储功能一起暂不引入 |
| 上游 DeepSeek 当前分支导入实现（`f93764e6`） | fork 已按 App 导出格式重新适配（第 19 节），语义与数据结构不同，不替换 |
| 上游 33/34 schema 与 `Migration_32_33` | 与 fork 迁移链、Workspace 字段、identityHash 冲突 |
| 上游 Gemini 搜索 trace 录制资源（`d3f128f3`、`14d60e44`） | 混用函数 + Google Search 的签名场景已由 fork 的 `GoogleToolCombinationTest` 手写覆盖（流式解析、toolCall/toolResponse 原样回传、续轮 buildContents）；录制 trace 与 `GoogleThoughtSignaturePartTest` 属可选回归资产，需要时再取 |

### 21.5 版本号与 README

- `app/build.gradle.kts`：`versionCode 197` / `versionName "3.3.0"`，与上游 `eb33917e` 对齐。
- README（中/繁）补「SillyTavern 角色卡导入」；上游删掉的暗色模式、多模态输入两行按 fork 现状保留，工作区描述继续用 fork 的 Android 原生 + termex 版本。
- 上游 README 的英文版差异（Phone Use、供应商顺序）fork 已具备，不再改动。

### 21.6 验证

- `:app:compileGithubDebugKotlin`、`:app:compileGithubDebugAndroidTestKotlin` BUILD SUCCESSFUL。
- `MarkdownParagraphsTest`（8 例）、`SettingsFieldsTest` 通过。
- `SettingsStoreTest` 在 Windows 上仍是既有的 `FileStorage` 重命名失败（7 例，含新增用例），与本次改动无关；新增用例逻辑与上游一致，需在 Linux/macOS 或真机验证。
- `:app:assembleGithubRelease`（含 `lintVitalGithubRelease`）BUILD SUCCESSFUL，3.3.0 / 197 的 APK 可正常打包。
- 真机需验证：旧库 34 → 35 升级、全新安装建 35、段落气泡在流式生成中的表现、安全模式清除超大世界书后不再闪退。

---

## 22. obscura Android 构建与浏览器 CLI（2026-11-17）

### 22.1 发布位置

- 源码与补丁：`https://github.com/AcE77505/obscura` 的 `android` 分支（fork 自 `h4ckf0r0day/obscura`，基于 `v0.2.7`）。
- 预编译产物：Release `android-v0.2.7`：
  - `libobscura-arm64-v8a.so`（约 74 MB）
  - `libobscura-x86_64.so`（约 78 MB）
  - `obscura-snapshot-arm64-v8a.bin` / `obscura-snapshot-x86_64.bin`（约 2.4 MB）
  - `SHA256SUMS`
- 上游源码不能直接交叉编译，修改清单见 22.2。

### 22.2 源码修改

1. `android/patched/v8`：`RUSTY_V8_ARCHIVE` / `RUSTY_V8_SRC_BINDING_PATH` 只对 android target 生效，避免 host build script 下载不存在的 Windows/Linux V8 归档。
2. `android/patched/deno_core`：Android 的 `errno_location()` 使用 bionic `__errno()`。
3. `crates/obscura-js/build.rs`：交叉编译改为读取 `OBSCURA_SNAPSHOT_FILE`，不再用 host V8 生成快照。
4. `crates/obscura-js/Cargo.toml`：删除 `[build-dependencies] deno_core`，避免为 host 构建 V8。
5. V8 归档：`android/prepare-v8.sh` 下载 `satouriko/rusty-v8-mobile@v150.4.0` 的 Android 静态库，合并 43 个 `simdutf__*` 转发、`__libcpp_verbose_abort`、compiler-rt 的 `clear_cache.o`。
6. 构建参数：NDK API 29、`sysroot`、`libunwind`、`c++_static`、BoringSSL 的 CMake/Go、16 KB 页对齐。

### 22.3 构建方式

- Linux/WSL/macOS：`./android/build.sh --abi arm64-v8a`（或 `x86_64`）。
- Windows：`.\android\build.ps1 -Abi arm64-v8a`（需要 Git Bash、Rust、NDK、Go、LLVM/libclang、CMake、Python、curl）。
- CI：`.github/workflows/android.yml`；`snapshot` job 在原生 arm64/x64 runner 生成快照，`build` job 交叉编译，tag `android-v*` 触发 release。
- 快照：`android/snapshots/obscura-snapshot-<abi>.bin`，缺失时从 Release 下载；arm64/x64 host 可用 `android/make-snapshot.sh` 生成。
- 输出：`android/dist/<abi>/libobscura.so`。

### 22.4 rikkahub 接入

- `app/src/main/jniLibs/{arm64-v8a,x86_64}/libobscura.so` 已放入仓库；`BundledExecutables` 把它链接成 `obscura` 并加入工作区 shell 的 `PATH`。
- 不再注册 `browser_fetch` / `browser_screenshot`；`BrowserTool.kt` 与对应测试已删除。
- 新增 `LocalToolOption.ObscuraCli`（旧 `browser` 值在 `normalized()` 中迁移），开关只影响系统提示是否声明 `obscura` CLI，不注册工具 schema。
- 开启 `ObscuraCli` 会自动开启 `WorkspaceShell` 和 `WorkspaceReadFile`。
- `WorkspaceReminderTransformer` 注入 `DEFAULT_OBSCURA_CLI_PROMPT`（可在「设置 → 工具提示词 → 本地工具 → obscura_cli」覆盖）。
- 提示词包含 `fetch` / `--dump` / `--eval` / `--selector` / `-s` / `--allow-private-network` / `--obey-robots` / `--stealth` 的用法和限制。
- 看图：`obscura fetch <url> -s shot.png --quiet` 后用 `read_file` 读取 PNG；`read_file` 对图片返回 `UIMessagePart.Image`（上限 8 MB），模型需支持图片。

### 22.5 APK 打包

- 保持原有逻辑：`ndk.abiFilters = arm64-v8a, x86_64`；`splits.abi` 生成 arm64/x86 split + universal；`useLegacyPackaging = true`，native lib 继续压缩。
- 未采用 `.apks` / `noCompress`：`libobscura.so` 需要 `extractNativeLibs=true` 才能进入 `nativeLibraryDir` 执行；split APK 若 Stored 则 `nativeLibraryDir` 为空，obscura 无法运行。临时添加的 bundletool 任务已移除。
- 版本：`versionCode 197` / `versionName "3.3.0"`。

### 22.6 验证

- obscura fork CI：`snapshot arm64/x64`、`build arm64/x64`、`release` 全部成功；Release `android-v0.2.7` 资产齐全。
- 真机（arm64 Android 10+）：`libobscura.so --version`、`fetch https://example.com --eval 'document.title'` 正常。
- rikkahub：`:app:compileGithubDebugKotlin`、`:app:assembleGithubRelease`（3.3.0/197）成功；APK 包含 `lib/arm64-v8a/libobscura.so` 与 `lib/x86_64/libobscura.so`。
- 待真机验证：工作区 shell 中 `obscura` 命令、`read_file` 读截图、提示词开关的实际调用。

### 22.7 注意

- `libobscura.so` 约 74/79 MB，两个 ABI 合计约 153 MB；universal APK 会明显变大，建议分发 arm64 split。
- 当前是“CLI + 提示词”方案，没有 `browser_fetch` 的参数 schema；模型需要按提示词自行拼命令，长页面要用 `head -c` 或 `--selector`。
- 交叉编译必须有目标架构快照；Windows 不能本地生成 arm64 快照，需从 Release 下载。
- 交互式浏览（点击/填表/登录）尚未接入；后续可考虑 `obscura mcp` 复用现有 MCP 体系。

---

## 23. 日志导出到本地（2026-11-23）

### 23.1 背景

「请求日志」页面展示的内容只存在于 `common/.../android/Logging.kt` 的 `recentLogs` 内存列表（最多 100 条），进程被回收或重启后全部丢失，也没法把日志拿给别人排查。本次在页面里补一个导出入口，不改动日志本身的存储方式。

### 23.2 实现

`app/.../ui/pages/log/LogPage.kt`：

- 在「记录请求」开关卡片下方新增「保存到本地」卡片（`SaveLogsCard`，`Download01` 图标，整行可点）。
- 点击时对 `Logging.getRecentLogs()` 按时间倒序取快照，用 `JsonInstantPretty` + `ListSerializer(LogEntry.serializer())` 编码为 JSON（条目带 `type` 判别字段），再通过 `ActivityResultContracts.CreateDocument("application/json")` 让用户选择保存位置。
- 默认文件名 `rikkahub-logs-yyyyMMdd-HHmmss.json`；真正的写入发生在 `CreateDocument` 回调里，用 `contentResolver.openOutputStream(uri)` 在 `Dispatchers.IO` 写入，成功/失败以 Toast 提示。
- 没有日志时只提示「暂无可保存的日志」，不弹文件选择器。
- 导出内容包含完整请求头与请求体（可能含 API Key 等敏感信息），只写到用户自己选定的位置，不做任何上传；导出后内存日志保持不变。

### 23.3 新增字符串

`log_page_save_logs`、`log_page_save_logs_desc`、`log_page_save_logs_empty`、`log_page_save_logs_success`、`log_page_save_logs_failed`（`values` / `values-zh`，其余语言回退英文）。

### 23.4 验证

- `:app:compileGithubDebugKotlin` BUILD SUCCESSFUL。
- `:app:assembleGithubRelease` BUILD SUCCESSFUL。
- 待真机验证：系统文件选择器落盘、导出的 JSON 可正常打开、导出的请求体/响应头内容完整。

---

## 24. 提示词精简（2026-11-23）

### 24.1 背景与测量

对一次真实请求（`/v1/chat/completions`，28,492 字符 system prompt）逐段测量，发现四类可压缩内容：

| 段落 | 精简前 | 精简后（约） | 主要问题 |
|---|---:|---:|---|
| `<memory_system>` + `<memory_format>` | 14,543 | 9,673 | 主对话每轮注入完整的写入格式规则；规则与 format 互相重复 |
| `**Skills**` + 技能列表 | 10,735 | 7,341 | 37 个技能每个 4 行 XML，描述最长 959 字符 |
| `<workspace>` | 2,183 | ~1,300 | 技能/工具/环境说明重复，旧模板还带 `workspace_shell` 旧名 |
| 助手管理段 | 582 | ~390 | 与工具 description 重复 |

合计约 28.5K → 19.2K 字符（-33%）。这是静态 system prompt 的节省，不含工具 schema 与对话历史。

### 24.2 记忆提示词

`app/.../data/ai/prompts/MemoryPrompts.kt`：

- `buildMemoryPrompt`（主对话）不再注入完整 `MEMORY_FORMAT_PROMPT`（约 4.3K），改为新的 `<memory_write_rules>`（约 1.1K），只覆盖“用户明确要求写入”所需的最小规则：frontmatter、`[stated]`、文件选择、敏感信息、编辑前 read/if_version、忘掉语义。
- `MEMORY_SYSTEM_RULES` 3.0K → 1.6K：`When to read` 4→3 条、`How to apply` 8→5 条、`When to write` 8→2 条；删除与 format、与 `memory_*` 工具 description 重复的 `Never store` / `if_version` 细节。
- `MEMORY_SYSTEM_INTRO` 压成两行。
- `buildMemoryConsolidationPrompt`（后台整理器）行为不变，仍使用完整 `MEMORY_FORMAT_PROMPT`。

### 24.3 工作区提示词

- `WorkspacePrompt.kt`：默认模板精简。目录说明合并成一行；技能与内置技能合并成一行；上传目录只读说明压成一句；删除重复的 `view_skill` / `export_skill` 用法（`**Skills**` 段已经说明）与逐工具说明。
- `WorkspaceReminderTransformer.kt`：
  - `buildToolList` 输出一行 `- File tools: ...`，保留 `toolPrefix`，远程段仍是 `ssh_*` 工具名。
  - `buildShellEnv` 把 `bash` 版本与额外工具合并成 `- shell runs bash (v); extra tools: ...`，去掉重复的 `Available commands` 行。
- **注意**：`DEFAULT_WORKSPACE_PROMPT` 只在设置里的 `workspacePrompt` 为空时使用。已经保存过自定义模板的设备不会自动更新，需要在「设置 → 工具 → 工作区提示词」点一次重置；旧模板里的 `workspace_shell` / `workspace_edit_file` 是历史工具名。

### 24.4 技能列表

`app/.../data/ai/tools/SkillsTools.kt`：

- `<available_skills>` 从每个技能 4 行改为单行 `<skill name="..." description="..."/>`。
- 列表中的 description 截断到 300 字符（完整描述仍由 `view_skill` 读取）；`MAX_SKILL_DESCRIPTION_LENGTH` 的 1024 硬上限不变。
- `escapeXml` 增加 `"` → `&quot;`，避免属性值闭合注入。
- 只影响系统提示里的列表，不影响 `view_skill` 的读取与执行；技能元数据本身未被修改。

### 24.5 助手管理段

- `data/ai/tools/local/AssistantConfigTools.kt` 与 `ToolPromptCatalog.kt` 的默认文本同步压缩（582 → ~390 字符），保留“只在用户要求时改、不能改当前助手、数组字段是 upsert、长文本用 *_file、replace_* 才清空”。

### 24.6 未改动的部分

- 用户记忆数据（`/profile.md`、`/preferences.md`、`/areas/*.md`）未修改。`profile.md` 里有一段 881 字符的静态文件索引，与运行时 `<memory_listing>` 重复，且不会随文件增删更新；这是用户数据，留给用户在 App 内自行处理。
- 未给 `MEMORY_FORMAT_PROMPT` 增加“不要把文件清单抄进 profile”的防回归规则；如果以后整理器再次生成索引段，需要再补。

### 24.7 验证

- `MemoryPromptTest`、`SkillsToolsTest` 通过。
- `assembleGithubRelease`：BUILD SUCCESSFUL（3m 31s，含 `lintVitalGithubRelease` 与 R8）。
- 待真机验证：重置工作区提示词后的实际注入、技能路由是否仍准确、用户说“记住”时主对话写入是否正常。

### 24.8 提示词改动的可见标记

- 新增 `app/.../data/ai/prompts/PromptCustomization.kt`：
  - `Settings.hasCustomizedWorkspacePrompt`：`workspacePrompt.trim()` 与 `DEFAULT_WORKSPACE_PROMPT.trim()` 不同即视为改过；旧版本保存下来的旧模板也会命中。
  - `Settings.hasCustomizedToolPrompt(name)`：`toolDescriptionOverrides` 或 `toolSystemPromptOverrides` 中存在该工具即视为改过；保存时改回默认会自动移除覆盖，所以不存在“假标记”。
- `ui/pages/setting/SettingToolPromptsPage.kt`：
  - 工作区提示词行、各分类行、分类内的具体工具行，右侧显示纯文本「已修改」。
  - 样式模仿助手列表的「当前使用」：`labelMedium` + 纯文本；颜色用 `tertiary`，与「当前使用」的 `primary` 区分。
  - 只表示“这一项被改过”，不展示内容、数量或修改次数。
- 新增字符串 `tool_prompts_modified`（`values` = Modified，`values-zh` = 已修改；其余语言回退英文）。
- 新增 `PromptCustomizationTest`：覆盖默认模板不标记、自定义/旧模板标记、按工具命中的覆盖。测试通过。

### 24.9 反馈中的软件问题修复

- **新增 `{{cur_datetime}}` 占位符**（`PlaceholderTransformer`）：
  - 默认助手模板用的是 `{{cur_date}}`，一直能正常替换；反馈里的 `{{cur_datetime}}` 来自自定义助手提示词，此前不在占位符集合里，会原样留给模型。
  - 新占位符输出本地化日期 + 短时间，精确到分钟；新增字符串 `placeholder_current_datetime`（`values` / `values-zh`，其余语言回退英文）。
  - 影响：它写在 system prompt 里会随请求变化，降低 prompt cache 命中；默认模板不使用，只有显式写它的助手受影响。
- **workspace 的 shell 表述去掉字面矛盾**（`WorkspaceReminderTransformer.buildShellEnv`）：
  - 原来第一行说命令直接跑在 `/system/bin/sh` + toybox，第二行又说 `shell` 用 bash。
  - 现在第一行只说“Android 上使用 toybox 工具，不是 Linux 发行版、没有包管理器”；`shell` 用 bash、额外工具列表放在第二行。未启用工具链时仍明确说明回退到 `/system/bin/sh`。
- **未修的低收益重复**：workspace 段的 “Read SKILL.md” 与 `**Skills**` 段说明；`<memory_write_rules>` 与 `MEMORY_SYSTEM_RULES` 的少量重叠。前者在未启用技能工具时是唯一提示，后者是主对话写入的兜底，保留。
- 验证：`:app:compileGithubDebugKotlin` 与 `PromptCustomizationTest` 通过。
- 注意：自定义工作区提示词需要在设置里重置一次，才能看到新的 shell 文案。

---

## 25. obscura 编译期可选（2026-11-23）

### 25.1 背景

obscura 的 `libobscura.so` 在 `jniLibs/arm64-v8a` 与 `jniLibs/x86_64` 合计约 153 MB，但它是可选的浏览器 CLI。之前所有构建都会带上，导致不需要它的用户也必须下载大包。

### 25.2 开关

- Gradle property：`-PwithObscura=true`，默认 `false`。
- `app/build.gradle.kts`：
  - 顶层 `includeObscura` 读取该 property。
  - `defaultConfig` 生成 `BuildConfig.INCLUDE_OBSCURA`。
  - `packaging.jniLibs.excludes += "**/libobscura.so"` 只在开关关闭时生效；`.so` 源文件仍留在仓库，但不会进入 APK。
- 代码分支（全部读 `BuildConfig.INCLUDE_OBSCURA`）：
  - `SettingsNormalization.withLocalToolMigration()`：关闭时移除旧的 `Browser` / `ObscuraCli` 开关，避免从带 obscura 的版本切回来时残留。
  - `WorkspaceReminderTransformer`：关闭时不注入 `DEFAULT_OBSCURA_CLI_PROMPT`。
  - `ToolPromptCatalog`：关闭时从「设置 → 工具提示词」列表中过滤 `obscura_cli`。
  - `AssistantLocalToolPage`：关闭时隐藏「Obscura CLI」开关。
- `BundledExecutables` 无需改动：`.so` 不存在时 `prepare()` 自然跳过，shim 不进入 PATH。

### 25.3 构建命令

```bash
# 不带 obscura（默认）
./gradlew assembleGithubRelease

# 带 obscura
./gradlew assembleGithubRelease -PwithObscura=true
```

两次构建会写同一个输出目录，需要分别保存产物；本次已复制为 `*-without-obscura.apk` / `*-with-obscura.apk`。

### 25.4 验证

| 产物 | 不带 obscura | 带 obscura |
|---|---:|---:|
| arm64-v8a | 16 MB | 49 MB |
| x86_64 | 16 MB | 51 MB |
| universal | 18 MB | 87 MB |

- 两次 `assembleGithubRelease` 均 BUILD SUCCESSFUL（3m 43s / 3m 39s，含 lintVital 与 R8）。
- 包体积差与 `libobscura.so` 的大小一致，说明排除生效。
- 待真机验证：不带包的工作区 shell 中 `obscura` 命令不存在、设置页无 Obscura 入口；带包行为与之前一致。

### 25.5 注意

- 两个版本使用同一个 `versionCode`，不能同时安装；切换安装前需卸载或覆盖安装。
- 从带 obscura 的版本覆盖安装到不带版本时，数据库里的 `obscura_cli` 开关会在设置归一化时被移除，不会留下无效开关。

---

## 26. 上游 3.3.1 同步（2026-11-24）

### 26.1 范围

`upstream/master` 从 `e033a47d` 前进到 `2435dbdf`（3.3.1），共 35 个提交。其中 3.3.0 的 19 个（`e033a47d..eb33917e`）此前已按第 20、21 节手工适配合入 fork，本次只处理 3.3.0 之后的 16 个。

### 26.2 已引入（无冲突，10 个）

| 上游提交 | 内容 |
|---|---|
| `bfac2440` | 发布时压缩 mapping 再上传 |
| `2cd6acac` | 修复开启 VPN 时应用内更新包无法下载 |
| `ce0e3607` | 允许删除内置默认助手，至少保留一个 |
| `a9e9e53a` | 移除自动关闭未使用模板 Issue 的工作流 |
| `1ed0a77c` | 新增商汤日日新图标并扩展 NVIDIA 匹配规则 |
| `358e2931` | bettertext 升级至 v0.1.6 |
| `e4646a77` | Markdown 导出写入消息时间 |
| `48a68f87` | 模型名最多显示两行 |
| `fbfb9926` | Google 模型列表缺 displayName 时回退到 modelId |
| `2435dbdf` | 版本号 3.3.1（`versionCode 198` / `versionName "3.3.1"`） |

统一用 `git cherry-pick -x` 逐个引入，保留了上游提交号。全部无冲突。

### 26.3 已适配（有冲突，6 个）

| 上游提交 | 冲突点 | 适配方式 |
|---|---|---|
| `63a5192d` 消息概览标出压缩点 | `ChatListPreview.kt` | 加 `PreviewRound.checkpoint`、分组条件与 `PreviewCheckpointCard`；检查点卡片不参与 fork 的多选 |
| `b7cf74dd` 识别被系统停掉的无障碍服务 | `LocalTools.kt` | 冲突只在 import 段，两边 import 都保留 |
| `a2479770a` 打 tag 自动发布工作流 | `.agents/skills/publish-release/SKILL.md` | 先前的 `551b0b70` cherry-pick 已消除冲突，直接合入；新增 `.github/workflows/release.yml` |
| `a8508e23` 导入含 `#` 文件名附件崩溃 | `DeepSeekImporter.kt`、测试 | 采用共享 `guessMimeTypeFromFileName`；删除 fork 自带的 `guessMimeType` 兜底；导入主体保留 App 导出格式 |
| `2d93676e` 安全模式页导出/导入备份 | `BackupManager.kt`、`DatabaseBackup.kt` | 保留 fork 的分项备份结构；新增 `DatabaseBackup.createFileSnapshot` 与 `BackupManager.createDatabaseSnapshot`，分项导出失败时回落到库文件快照；`SafeModeActivity` 改用 `BackupSelection` |
| `41d77f1e` 快速入门页 | DI、备份页、8 个 `strings.xml` | 新增 7 个 QuickStart 文件；`DeepSeekMigrator` 与统计字段适配 fork 的导入模型；未采用 Rootfs 相关 import 与 `workspace_detail_storage_*` 文案；备份页保留 fork 的「选择助手 + 预览」流程 |

### 26.4 顺带修复

- `BackupSettingsFields`（`data/datastore/BackupItem.kt`）缺少 `toolNameDisplay` 字段，导致 `BackupSettingsFieldsTest` 一直失败。该问题由 `c6c08d90` 引入 `toolNameDisplay` 时漏更新备份资源清单造成，与本次同步无关；本次补上并让测试通过。

### 26.5 验证

- `:app:compileGithubDebugKotlin` BUILD SUCCESSFUL。
- `:app:testGithubDebugUnitTest`：584 个测试，9 个失败，全部是 Windows 上 `FileStorage` 的 `atomicMoveTo` 重命名失败（与第 7.4 节记录的同类问题一致）；`BackupSettingsFieldsTest` 的失败已修复。
- `spotlessCheck` 通过。
- 真机待验证：消息概览压缩点卡片与多选共存、安全模式下导出/导入备份、快速入门页的 DeepSeek 导入与模型配置提示。

---

## 27. 系统事务、定位与请求前缀（2026-11-25）

参考 dsh-Go / Gimi 的工具设定补齐系统能力，同时新增前端排查用的「请求前缀」页。本节还记录了同批次一起提交的动态工具（见 27.5）。

### 27.1 system_intent（系统事务）

新增 `app/src/main/java/me/rerere/rikkahub/data/ai/tools/local/SystemIntentTool.kt`，单个聚合工具 `system_intent`，用 `kind` 参数分派六种系统调用：

| kind | Intent | 说明 |
|---|---|---|
| `alarm` | `AlarmClock.ACTION_SET_ALARM` | `days` 用 1=周一…7=周日，内部转成 Java `Calendar` 的 `it % 7 + 1` |
| `timer` | `AlarmClock.ACTION_SET_TIMER` | `EXTRA_SKIP_UI=false`，打开计时器界面而不静默创建 |
| `dial` | `ACTION_DIAL` + `tel:` | 只填号不拨出；号码限数字、`+`、`-`、空格、括号（拒绝 `*#` 服务码） |
| `sms_draft` | `ACTION_SENDTO` + `smsto:` | 只起草不发送，`number` 可省略 |
| `share` | `ACTION_SEND` + `text/plain` | 指定 `app` 时 `setPackage` 直达，否则弹系统选择器 |
| `navigate` | 高德 → 百度 → `geo:` | 逐级降级，每级先验 `resolveActivity` |

约定：**只唤起、不代完成**。返回 `success` + `opened_app` + `note`（提示模型不要让用户以为已完成）。失败（`ActivityNotFoundException` / `SecurityException`）返回可读 `error` 而不是抛异常。

`calendar` 分支**未实现**：fork 已有 `calendar_create` 直接写 `CalendarProvider`，两者语义不同，避免模型选错。

### 27.2 get_current_location（定位）

新增 `LocationTool.kt` + `GeoCoordinates.kt`。

- 系统原始坐标是 WGS-84；国内下游要高德的 GCJ-02、百度的 BD-09，三者相差数百米（天安门附近实测 WGS-84→GCJ-02 约 554 m，GCJ-02→BD-09 约 884 m）。
- 结果**同时返回三套坐标**（`wgs84` / `gcj02` / `bd09`），由模型按下游地图选字段，不设默认值。
- `GeoCoordinates.kt` 是纯数学转换，无网络依赖；境外坐标（`outOfChina`）原样返回，调用方不必先判断地域。
- `prefer_fresh=true`（默认）用 `requestLocationUpdates` 等新定位，15 秒超时后回退 `getLastKnownLocation`；结果里 `fresh_fix` 标明是新测还是缓存。
- **不做逆地理编码**：`Geocoder` 依赖 Google Play 服务，国内设备多数返回空。返回 `note` 明确说明这是原始坐标。
- 权限：`ACCESS_COARSE_LOCATION`（必需）+ `ACCESS_FINE_LOCATION`（可选），走现有 `rememberPermissionState` / `PermissionManager`。

### 27.3 请求前缀（原「请求预览」）

会话菜单新增入口，展示每轮请求开头那段固定内容的原文，供排查提示词。默认关闭，开关在「设置 → 偏好设置 → 界面偏好设置 → 会话菜单」。

实现要点：

- `ChatRequestFactory.previewRequest(turn)` → `buildStep(..., includeHistory = false)`。与真实请求共用同一组装路径，因此系统提示词拼接、记忆注入、各工具 `systemPrompt`、动态工具路由、输入转换器链都实际跑过。
- `includeHistory = false` 时**不追加任何历史消息**，只保留两段 `isSynthetic` 系统消息（系统提示词 + 动态工具路由块）与工具定义。附带好处：不会对历史消息触发 OCR 等输入转换副作用。
- 不含 API Key：凭证在 provider 层组装，从不进入 `StepRequest`。
- 开关关闭时菜单第一项仍是「对话地图」；`groupCount` 与 `itemShape` 的 index 动态计算，圆角始终正确。

### 27.4 工具设置页重排（承接 27.1–27.3）

`SettingToolsPage.kt` 按「用户进这页要做什么」重排为六段，每段都有分组标题：

```
搜索框
① 动态工具
② 常用工具（时间 / 询问用户 / 全部本地工具 →）
③ 代码与文件（读取 / 写入 / 编辑 / 命令执行 + 超时、自动停止、后台命令 / 工具审批）
④ 工作区（工作区 → / 终端目录 →）
⑤ 路径打开方式（MT / 系统 / 每次询问）
⑥ 高级（助手配置 / 子代理 →）
⑦ 显示（工具标识符）
```

配套行为改动：

- **页内搜索框**：复用 `SettingSearchIndex` 条目，按 `TOOL_PAGE_TARGETS` 过滤。
- **从属配置置灰而非隐藏**：命令执行关闭时，超时阈值、自动停止、并发上限、完成提示置灰保留，不再整块消失。
- **级联说明**：写入/编辑在读取关闭时副标题改为「需先开启「读取文件」」，不再静默禁用。
- **审批按已启用工具过滤**：`APPROVAL_TOOLS` 改为 `Triple(toolName, labelRes, LocalToolOption)`，未启用的工具不在弹窗出现，全空时显示空状态。
- **默认开启四项**：`DEFAULT_LOCAL_TOOLS = [TimeInfo, AskUser, ChartDisplay, WorkspaceReadFile]`，均为只读或无副作用能力；写/编辑/命令/助手配置仍默认关闭。
- 删除死资源 `setting_path_open_ask_desc`、`setting_path_open_preference`、`setting_tools_switches`、`setting_tools_shell_timeout`、`setting_tools_shell_background`（8 个语言文件）。

### 27.5 动态工具（同批次提交）

`app/src/main/java/me/rerere/rikkahub/data/ai/tools/dynamic/` 新增 8 个文件（`DynamicTools`、`CapabilityCatalog`、`CapabilityEntry`、`CapabilityRouteRenderer`、`DeferPolicy`、`DynamicToolEntries`、`Bm25`、`Tokenizer`）。

- 体积超过阈值的工具不再随每次请求发送，改由模型用 `search_tools` 检索、`call_tool` 调用；内置工具始终发送。
- `DynamicTools.DISABLED` 表示关闭态；`ChatTurnContext` 新增 `dynamicTools` 字段。
- 设置项在「设置 → 工具 → 动态工具」：开关 + 始终加载白名单（支持 `*` / `?` 通配符）。
- 调研记录见 `docs/references/capability-tool-search-research.md`（未实现部分的设计参考）。

### 27.6 测试与验证

- `:app:compileGithubReleaseKotlin` BUILD SUCCESSFUL。
- `assembleGithubRelease` BUILD SUCCESSFUL，产出 3 个 APK（arm64-v8a / universal / x86_64）。
- `SettingsToolDependencyTest`：原 `every tool is disabled by default` 断言与新默认值冲突，替换为 `common read-only tools are on by default`，同时反向断言写/编辑/命令/助手配置仍默认关闭。
- 坐标转换用独立脚本验证：天安门附近偏移量在百米级，境外坐标（巴黎）输入输出完全一致。
- 真机待验证：六个 kind 各自唤起的目标界面、定位三套坐标在国内地图的实际偏差、请求前缀页在长对话下的组装耗时。

### 27.7 已知限制

- `system_intent.navigate` 的 `lat`/`lng` 只接受 GCJ-02。模型若误传 `wgs84` 字段仍会偏约 500 m，目前靠工具描述约束。更稳妥的做法是给 `navigate` 加 `coord` 参数并在内部统一转换。
- 请求前缀开关是全局的（存在 `DisplaySetting` 的 JSON 里），无法按助手或对话单独开关。
- `values-ar` / `values-de` / `values-ja` / `values-ko-rKR` / `values-ru` / `values-zh-rTW` 尚未补新增文案的译文，回退到英文；`tools/i18n` 需要 bun，当前环境未安装。

---

## 28. 插话功能与日志诊断（2026-11-28）

用户可以在模型生成中途插话，让当前这一轮直接看到新指令，而不是等这一轮结束再另开一轮。同批还补齐了排查插话是否生效所需的日志能力，并对导出日志里的凭据做了脱敏。

本批次共 29 个文件（`+2016 / -110`），其中 2 个是调研文档（`docs/references/onboarding-ux-research.md`、`settings-catalog.md`）。

### 28.1 插话的数据模型

新增 `UIMessagePart.Steer`（`ai/src/main/java/me/rerere/ai/ui/UIMessagePart.kt`）：

| 字段 | 说明 |
|---|---|
| `parts` | 插话内容，与普通用户消息一致，可带附件 |
| `createdAt` | 用户实际发出插话的时间，拆成 user 消息时用它，时间提醒据此算间隔 |
| `diagnosticId` | 仅用于日志关联，`@Transient`，不进历史存储和 provider payload |

`Steer` 与已有的 `Notice`（运行时事件，如后台命令结束）走同一条通道：生成中由 agent 循环在轮到模型回复时追加到助手消息末尾，之后随会话保存。区别只在语义与展示——`Steer` 是用户说的话，按用户消息显示；`Notice` 是运行时事件，标 `isSynthetic`。

为此抽出 `UIMessagePart?.isInlineUserPart()` 判断，凡是「内联在助手消息里、请求时要拆成 user 消息」的 part 都走它，避免新增 part 类型时漏改排序或空消息判断。

### 28.2 注入时机：只在请求边界

`AgentLoop`（`ai/src/main/java/me/rerere/ai/agent/AgentLoop.kt`）有两处注入点：

1. `generateStep()` 开头调用 `appendPendingParts()`，把待发内容追加到本轮助手消息末尾。这里有个原有约束：续写普通回复时最后一个 part 不是执行完的工具或通知，追加会把续写变成新的一轮，所以默认跳过。
2. 模型这一步没有再调用工具、本来要结束时（`steps > 0` 分支），先问 `hasPendingSteers()`，有插话就 `appendPendingParts(force = true)` 再请求一次，而不是直接 `Completed`。

**没有采用「流式输出中途打断」的方案**。曾经实现过一版：流式正文每收到一块就检查插话，命中就抛异常中断当前请求，保留已生成内容后重新请求。后来回退了，原因是：

- Claude / Gemini 的思考块必须带签名才能回传，签名只在块结束时下发；中途打断会得到缺少签名的半截思考，发给模型会被拒。
- 打断可能停在工具调用中途，参数不完整，只能丢弃，用户看到的是「话说一半没了」。

现在的语义是：**当前响应完整保留，插话在下一次请求边界注入**。代价是插话不会立刻生效（要等当前这段输出结束），换来的是思考和工具调用都不会被截断。这与 Reasonix 的做法一致。

`hasPendingSteers()` 是新增的 `AgentHooks` 方法，实现方应当只读内存，不能做 IO 或长时间挂起。只有用户插话算数，`Notice` 不算——否则每一轮结束前都要白请求一次。

### 28.3 拆成 user 消息

`Notices.kt` 有两个拆分函数，分工不同：

| 函数 | 时机 | 处理 |
|---|---|---|
| `extractSteers()` | 输入转换器**之前** | 把 `Steer` 拆成 user 消息，让文档解析、OCR、模板、用户正则和普通用户消息一样作用在它身上，否则插话里的附件会被静默丢掉 |
| `expandNotices()` | 输入转换器**之后** | 兜底：万一哪条组装路径漏了 `Steer`，在这里再拆一次；同时把 `Notice` 拆成 `isSynthetic` 消息，避免被套上模板和时间提醒 |

拆出来的插话消息**不标 `isSynthetic`**，因为它确实是用户说的话，应该走普通用户消息的整条处理链。

`toSortedMessageParts()` 在存在 `Steer` 或 `Notice` 时跳过排序——这两类 part 的位置决定它在请求里插在哪，排序会把它挪到推理之后。

### 28.4 发给模型时的提示词标记

插话拆出来就是一条普通 user 消息，模型只能靠位置猜它是不是中途插入的。加上一行固定前缀，模型才知道这是当前任务的补充指引，而不是新任务或纠正。

参考 Reasonix（`internal/state/sessionstore/steertext.go` 的 `MidTurnSteerPrefix`），在 `Notices.kt` 新增：

```kotlin
const val MID_TURN_STEER_PREFIX: String =
    "[Mid-turn steer queued by the user. Do not treat this as a new task; " +
        "use it only as additional guidance for the current task after completing the current step.]"

fun String.stripMidTurnSteerPrefix(): String =
    removePrefix(MID_TURN_STEER_PREFIX).removePrefix("
")
```

`markedAsMidTurnSteer()` 只给 `Text` part 加前缀，附件原样保留。**前缀只加在发给模型的副本上**：会话里存的 `UIMessagePart.Steer` 仍是用户原话，所以 UI 气泡、Markdown 导出、历史回放都不需要改动，也不会显示这行英文。

### 28.5 发送侧：什么时候算插话

`ConversationSession.isSteerable` 决定一条新消息是插话还是排队等下一轮：

```kotlin
val isSteerable: Boolean
    get() = state.value.isAwaitingToolApproval ||
        (isGenerating && activity.value == SessionActivity.Generating)
```

两个条件都算「这一轮还没结束」：

- **正在生成**：任务槽里是生成而不是压缩。
- **等待工具审批**：任务槽已经空出来（`isGenerating` 为 false），但审批完这一轮会继续。这一条是后加的——`shell` 默认需要审批，审批期间发的消息原本会被当成普通消息排到下一轮，导致插话「不生效」。

`ConversationSessionManager.getSteerableFlow` 用 `combine` 同步维护同一判断，供界面显示提示。

`ConversationInbox` 相应扩展：

- `QueuedMessage.steer` 标记这条排队项是插话。
- `takePendingParts()` 按放入顺序取走「通知 + 未在编辑的插话」，包成 `UIMessagePart.Steer`；不受队列暂停影响。
- `hasPendingSteers()` 只看未在编辑的插话。
- `takeNext()` 里，这一轮已经结束还留在队列里的插话按普通消息发出（`steer = false`）。

### 28.6 界面

- **输入框**（`ChatInput.kt`）：可插话时显示提示条「现在发送会插进当前回复」。
- **消息气泡**（`ChatMessage.kt`）：`Steer` 按用户消息渲染，带「插话」标签，内容按普通用户消息的规则处理正则替换。
- **队列面板**（`MessageQueuePanel.kt`）：插话用不同图标和颜色区分，标签为「插话」而非序号。
- **Markdown 导出**（`ConversationExport.kt`）：插话以 `> **Interjection**` 开头导出，内容按用户内容处理。
- 新增两条字符串：`chat_page_steer_label`、`chat_page_steer_hint`。

### 28.7 日志诊断

插话「有没有生效」从对话内部看不出来，所以加了一条诊断链。`AgentHooks` 新增四个钩子：

| 钩子 | 时机 |
|---|---|
| `onModelRequestStarted(step)` | 请求发给 provider 之前 |
| `onModelRequestCompleted(step, message)` | provider 返回且输出转换完成后 |
| `onModelRequestFailed(step, error)` | 请求或输出处理失败 |
| `onRunFinished(reason)` / `onRunFailed(error)` | 整轮结束或失败 |

`StepRequest` 新增 `steerDiagnostics: Map<Uuid, Boolean>`，记录每条插话的 ID 和它的 user 消息是否在请求准备后仍然存活。`ChatRequestFactory` 用 `diagnosticId` 优先、`createdAt` 兜底在最终 `requestMessages` 里定位。

日志标签 `Interjection`，事件序列：

```
queued → attached_to_agent_message → provider_request_started in_prompt=true → response_received → agent_run_finished
```

`LogPage.kt` 增加说明文案，`strings.xml` 新增 `log_page_interjection_diagnostics_desc`。

同批给标题/建议生成加了 `ModelTask` 日志（`request_started` / `task_failed` / `request_failed`），记录模型、provider 和失败原因，便于定位「标题生成 402」这类和主对话无关的失败。

**已知不足**：`in_prompt` 只验证「消息在请求里」，不校验文本里有没有前缀；请求体超过 64KB 时会被省略，看不到实际内容。

### 28.8 日志导出凭据脱敏

`RequestLoggingInterceptor.kt` 原本只对 `Proxy-Authorization` 请求头打码，URL 查询参数和请求体里的 key 会原样落进导出的日志文件。本批次补齐：

| 位置 | 处理 |
|---|---|
| 请求头 | `isSensitiveLogHeader()` 匹配 authorization / apikey / token / secret / cookie，值替换为 `██` |
| URL | `redactLogSecrets()` 清空 username / password，敏感查询参数（key、api_key、token、secret、password、signature 等）替换为 `██` |
| 请求体 / 响应体 | 正则替换 JSON 里的敏感字段、`Bearer xxx`、以及 URL 形式的 `?key=` |
| 响应体 | 只在状态码 ≥ 400 且是 text/json 时抓取，上限 4KB，超出标记 `[truncated]` |
| 请求体 | 流式（`isOneShot`/`isDuplex`）直接省略；上限 64KB；长度未知也省略 |

限制说明：正则只覆盖常见字段名，自定义鉴权头或非标准字段仍可能漏过。抓取响应体用的是 `peekBody`，不会消费原响应。

### 28.9 测试与验证

- `AgentLoopTest`：插话在步骤边界续轮、只有通知不续轮、工具执行期间入队的插话随下一次请求发出、思考链中途不打断。
- `NoticesTest`：插话保留自己的 parts 且不标 synthetic、前缀确实加上、附件不被污染、`stripMidTurnSteerPrefix` 能还原。
- `ConversationInboxTest`：插话与通知按顺序取走、编辑中的插话不被取走、轮次结束后残留的插话按普通消息发出、暂停不阻止取走插话、工具执行期间入队的插话随结果一起取走。
- `RequestLoggingInterceptorTest`：URL、请求头、请求体、响应体的脱敏与截断。
- `:ai:testDebugUnitTest` 全绿；`assembleGithubRelease` BUILD SUCCESSFUL，产出 3 个 APK。

真机实测（`deepseek-v4.1-flash` 经第三方中转）：插话在 `sleep 5` 正常返回后 1 秒内随请求发出，`in_prompt=true`，模型正常回应。

### 28.10 已知限制

- **插话不会立刻生效**：只在请求边界注入，当前这段输出会完整写完。这是为保住思考签名和工具调用完整性做的取舍。
- **前缀可能被模板包裹**：`extractSteers()` 在输入转换器之前加前缀，若助手配置了 Pebble 模板，前缀会被套在模板内部而非消息开头。彻底解决要把加前缀挪到所有输入转换器之后。
- **空内容插话**：`takePendingParts()` 不重新校验内容，若入队时 `parts` 里有空白 `Text`，会生成一条「只有前缀、没有内容」的消息。
- `stripMidTurnSteerPrefix()` 目前只有测试在用，生产代码没有调用点；会话里存的是原话，暂时不需要。
- 未做 i18n：前缀是英文，`values-ar` 等语言目录未补新增文案。

---

## 29. 加回 Linux(PRoot) 工作区（2026-12-01，PR #3）

历史上 fork 为保住「Android 原生 + termex」本机工作区，删除了上游的 `WorkspaceBackend` + PRoot/Rootfs 架构（见第 7.3 节历史说明）。本批次以「贴上游骨架、未来同步冲突最小」为目标重搭 `workspace` 模块，加回 PRoot，工作区最终支持三类：**本地沙箱（Android 原生）/ Linux(PRoot) / SSH**。

### 29.1 架构：贴上游 WorkspaceBackend 骨架

- 引入上游 `WorkspaceBackend` 接口 + `WorkspaceLayout`；各工作区类型用各自的 backend 实现：
  - `LocalWorkspaceBackend`：PRoot（在 rootfs 内执行命令/读写文件/终端），取自上游。
  - `HostWorkspaceBackend`：**新增**，承载 fork 原有的「Android 原生 `/system/bin/sh` + toybox」本机沙箱，作为并列插件，不污染上游共有文件。
  - SSH：仍用 fork 自有 `SshRunner`（未迁移到上游 `SshConnectionPool`/跳板机，降低回归风险）。
- PRoot 全套取自上游：`ProotShellRunner`、`RootfsInstaller`、`RootfsPatcher`、`ProotTermination`，以及 `workspace/src/main/jniLibs/{arm64-v8a,x86_64}/libproot_{exec,loader}.so`（共 4 个，约 0.6MB）。

### 29.2 数据层

- `WorkspaceEntity`：新增 `TYPE_LINUX = "LINUX"` 与 `isLinux`；`TYPE_LOCAL` 语义仍为「本地沙箱（Android 原生）」，`TYPE_SSH` 不变。三类并存。
- rootfs 状态复用已有的 `workspaces.shell_status` 列（DISABLED / INSTALLING / READY），**无需新增列、数据库版本不变（仍 35）**。
- 声明（declared）按类型互斥：本地 / Linux / SSH 各允许声明一个，三者可同时声明。
- `WorkspaceRepository`：`executeCommand` / `startBackgroundCommand` / `backend` / `terminalLaunch` 按类型分流（SSH→`sshRunner`；Linux→PRoot；本地→Host）。

### 29.3 rootfs 安装

- 下载 Ubuntu base（`ubuntu-base-24.04.3-base-<arch>.tar.gz`），**按设备 ABI 选**：`arm64-v8a`→`arm64`，`x86_64`→`amd64`（旧实现硬编码 arm64 的 bug 已修正）；用户可在安装弹窗改写 URL，重装失败会保留原 rootfs。
- `RootfsInstaller` 解包到 `workspaceDir/linux/`，`bin/sh`/`bin/bash` 齐全；`RootfsPatcher` 在每次执行前修补 `etc/resolv.conf`（默认 DNS 现为 `8.8.8.8` / `223.5.5.5`，**已移除不可达的 1.1.1.1**）、`hosts`、`hostname`、`locale`、`group`。

### 29.4 挂载表与终端

- 命令执行与终端共用**同一份 bind 挂载表**（来自 DI）：`/upload`、`/tool_outputs`、`/skills`、`/builtin_skills` 等，终端也能看到上传目录（历史 bug 已规避）。
- `terminalLaunch` 用共享挂载表在 rootfs 内起 shell；SSH 终端仍走 `ssh -tt`。

### 29.5 提示词与工具

- `WorkspaceReminderTransformer` 按声明的工作区类型分别渲染 `<workspace>` 段：Linux 段给出 Ubuntu/PRoot、`/workspace`、`/upload` 等挂载路径；工具清单按前缀区分（Linux 组 `linux_*`）。
- 工具分组：host 组无前缀（`shell`/`read_file`…），Linux 组 `linux_` 前缀，SSH 组 `ssh_` 前缀；三者可同时挂载，靠工具名前缀与提示词区分。
- **PRoot(Linux) 工作区不再注入 termex 工具链**：命令/后台/终端/backend 均传 `toolchain = null`，rootfs 用自带 bash/apt，避免 termex 的 bin 抢命中或挂载污染；termex 工具链仅对本地沙箱有意义。
- 聊天 UI：`ShellToolUI` 等 6 个工作区工具卡片标题按工具名前缀加来源标签（`Linux (PRoot) · ` / `SSH · `，host 不加），解决多工作区并存时都显示为「Shell」的混淆。

### 29.6 UI

- `WorkspaceDetailPage`：连接类型由开关改为**三选一**（本地 / Linux(PRoot) / SSH）；PRoot 显示 rootfs 安装卡片（状态/进度/重装/可改 URL 的安装弹窗），命令环境卡片三分支——PRoot 不显示 termex 工具链开关，显示「Linux (PRoot)」并保留终端入口。
- `WorkspaceSelectSheet`、`FilesPicker`、`@` 补全、`WorkspaceDocumentsProvider` 中 `isSsh` 判断扩展为「是否远程 / 是否 PRoot」。
- 连接类型按钮文案「本地沙箱」简化为「本地」（8 种语言）。

### 29.7 相关文件

| 文件 | 说明 |
|---|---|
| `workspace/.../WorkspaceBackend.kt`、`LocalWorkspaceBackend.kt` | 取自上游的骨架与 PRoot 实现 |
| `workspace/.../HostWorkspaceBackend.kt` | 新增：fork 的 Android 原生沙箱 backend |
| `workspace/.../ProotShellRunner.kt`、`RootfsInstaller.kt`、`RootfsPatcher.kt`、`ProotTermination.kt`、`UbuntuRootfs.kt` | PRoot 后端、下载安装、修补、终止、默认 URL |
| `workspace/.../jniLibs/{arm64-v8a,x86_64}/libproot_{exec,loader}.so` | 4 个原生二进制 |
| `workspace/.../WorkspaceManager.kt`、`WorkspaceShellRunner.kt` | 回填 `linuxDir`/`hasRootfs`/`rootfsShell`/挂载常量与 `WorkspaceShellContext`（含 `linuxDir`/`bindMounts`/`shellCompatibilityMode`） |
| `data/db/entity/WorkspaceEntity.kt`、`data/repository/WorkspaceRepository.kt`、`di/RepositoryModule.kt` | `TYPE_LINUX`、三分流、挂载表注入 |
| `data/ai/tools/local/LocalTools.kt`、`data/ai/tools/WorkspaceTools.kt`、`WorkspaceReminderTransformer.kt` | 按类型分流工具与提示词 |
| `ui/pages/extensions/workspace/*`、`ui/components/message/tools/WorkspaceToolUIs.kt` | 三类 UI、rootfs 安装卡、来源标签 |

### 29.8 已知限制 / 注意

- **PRoot 与 chroot 的区别**：能控制下载/解包/PRoot 不等于能做 chroot。chroot 需 root（`mount`/`pivot_root` 要特权），且要真挂 `/proc`/`/sys`/`/dev`/`/devpts`/`/dev/shm`、修 dev 软链、退出时清理挂载；非 root 上 PRoot 已是上限。若要 chroot，只能做成「已 root 设备可选后端」，同一份 rootfs 目录可直接复用，但要另写挂载/卸载生命周期（参考 tmoe 的 chroot 脚本）。
- **真机验证未做**：rootfs 下载安装、PRoot 内 bash/apt、终端、后台命令、三类切换目前只到「编译通过 + 代码审查」，需在设备上（arm64 与 x86_64）实测。
- **SSH 未迁移上游实现**：fork 保留自有 `SshRunner`；上游 `SshConnectionPool`/跳板机特性本 fork 仍不提供。
- 安装 rootfs 是长任务，需联网下载数十 MB；`UbuntuRootfs` 默认 URL 指向 `cdimage.ubuntu.com`，发行版升级后可能 404，用户可在安装弹窗改 URL。

---

## 30. SSH 工作区迁移到上游 JSch 实现（2026-12-08，PR #4，待合并）

把 fork 自有的 `SshRunner`（借用 `bin.mt.termex` 的 `ssh` 二进制、每条命令起一个 `ProcessBuilder` 进程）换成上游的 `SshConnectionPool` + `SshWorkspaceBackend`（JSch 内嵌），并在**新基座之上**重新实现 fork 的既有能力。

### 30.1 引入的上游文件

```
workspace/src/main/java/me/rerere/workspace/ssh/{SshConfig,SshConnection,SshConnectionPool,SshShell,SshWorkspaceBackend}.kt
app/src/main/java/me/rerere/rikkahub/data/model/SshWorkspaceSettings.kt
app/src/main/java/me/rerere/rikkahub/ui/pages/extensions/workspace/{WorkspaceSshEditorPage,WorkspaceSshEditorVM,SshTerminalTransport}.kt
workspace/src/test/java/me/rerere/workspace/ssh/{SshJumpHostTest,SshWorkspaceBackendTest}.kt
```

依赖 `jsch 2.28.8` / `bouncycastle 1.86` 在迁移前就已存在于 `gradle/libs.versions.toml` 与 `workspace/build.gradle.kts`，本次无需改动。

### 30.2 保留的 fork 能力（全部在上游基座之上重建）

| 能力 | 落地位置 |
|---|---|
| Termux/Linux 一键初始化与重连 | `workspace/src/main/assets/ssh/*.sh`（7 个模板）+ `SshRunner.setupCommand` / `reconnectCommand` |
| 公钥一键导入 | `assets/ssh/public_key_import.sh` + `SshRunner.importKeyCommand`，入口在 `WorkspaceSshEditorPage` |
| SSH 密钥管理页 | `SshKeyPage` + `SshRunner.ensureKeyPair` / `exportKeyPair` / `importKeyPair` |
| 备份携带 `files/ssh/` | `BackupManager` 的 `SSH_DIR` 导入导出与白名单校验 |
| AI 直接写文件 | `ssh_write_file` / `ssh_edit_file` 保留；`SSH.capabilities().fileWriteTools = true` |

### 30.3 关键决策

| 决策点 | 结论 |
|---|---|
| 认证方式 | 只保留密钥认证；不引入密码 / passphrase |
| 凭据存储 | 不用 Android Keystore；私钥仍为 `files/ssh/id_ed25519` 明文文件，`ssh_config.encryptedPrivateKey` 实际存明文（代码注释已标注） |
| 主机指纹 | 保持 fork 语义：首次自动记录，之后变化即拒绝；不使用上游的首次弹窗确认 |
| 配置界面 | 用上游独立编辑页 `WorkspaceSshEditorPage` |
| 跳板机 | 保留（`SshJumpHostSettings` + `SshJumpHostTest`） |
| 工具命名 | 保留 `ssh_` 前缀，避免历史对话中的工具名失配 |
| 工作区类型 | `HOST`（Android 原生沙箱）/ `LOCAL`（PRoot）/ `SSH` 三类并存；上游 `WorkspaceType` 只有后两者，`HOST` 为 fork 新增 |

### 30.4 原子写

上游默认把 `SSH.capabilities().fileWriteTools` 置为 `false`，原因是 SFTP `put(..., OVERWRITE)` 会先把远端文件截断为 0 字节，中途断线会留下残缺文件。

本 fork 改用同目录临时文件 + `rename`：

```kotlin
put(ByteArrayInputStream(bytes), tmpPath, ChannelSftp.OVERWRITE)
rename(tmpPath, targetPath)   // 同一文件系统内原子替换
```

失败时清理临时文件；`SSH_FX_OP_UNSUPPORTED` 时记日志并回退到直接写（不静默）。`SshWorkspaceBackendTest.failedAtomicWriteKeepsOriginalFile` 覆盖该路径。

### 30.5 数据迁移 35 → 36

`Migration_35_36` 把 `workspaces` 的 `ssh_host` / `ssh_port` / `ssh_username` / `ssh_root` 四列转换成单列 `ssh_config`（`SshWorkspaceSettings` 的 JSON），字段映射 `host` / `port` / `username` / `remoteDir`。旧列保留不删，便于回滚。

### 30.6 验证状态

| 命令 | 结果 |
|---|---|
| `:workspace:compileDebugKotlin` | 通过 |
| `:app:compileGithubDebugKotlin` | 通过 |
| `spotlessCheck` | 通过 |
| `:workspace:testDebugUnitTest` | 45 个测试，23 失败，8 跳过 —— **Windows 环境限制，非代码缺陷** |

各平台差异：

- 上游 SSH 测试把 `tempFolder.newFolder("remote").path`（Windows 路径 `C:\Users\...`）当作**远端**路径，而生产代码要求 POSIX 绝对路径（`SshWorkspaceBackend.kt` 的 `require(normalized.startsWith("/"))`，与上游一致）。
- 测试服务器用 `ProcessShellFactory(command, "/usr/bin/env", "/bin/sh", "-c", command)`，写死 POSIX shell。
- 上游 CI 为 Linux；这批测试本身是 Linux-only。

**结论：这 23 个失败需在 Linux/macOS 或 CI 复跑确认，不代表迁移逻辑有问题。** 与第 7.4 / 18 / 21 节记录的 Windows 测试口径属同类，但根因不同（那几处是 Datastore 的 `atomicMoveTo`）。

### 30.7 已知限制 / 注意

- **真机验证未做**：密钥备份/恢复、公钥导入、Termux/Linux 初始化与重连、首次连接与指纹变化、跳板机认证、SSH 终端与 SFTP 原子写、工作区备份恢复，均需在设备上实测。
- **凭据为明文**：不用 Keystore 意味着 `ssh_config` 里的私钥是明文，备份包里 `files/ssh/` 也是明文；导出备份时需提示用户妥善保管。
- **`SshRunner` 被裁剪**：连接 / 执行 / 文件读写方法已删除，只保留密钥管理与命令模板渲染；`WorkspaceRepository` 的 SSH 分支改走 `SshWorkspaceBackend`。
- **原子写的 rename 回退**：极少数 SFTP 实现不支持 rename，此时会退回直接写并记警告日志，该路径仍有截断风险。

---

## 31. Windows 远端 ssh_shell 失效修复（2026-12-09）

用户从对话导出里发现：连 Windows 远端（`77505@192.168.1.20:55567`）时，`ssh_shell` 每次都回
`'env' 不是内部或外部命令`；单独命令（`echo hello` / `ver` / `whoami`）返回 exitCode 1 且 stdout 为空，
只有带 `&` 的链式命令才「看起来能用」，输出末尾还多一个单引号。文件类工具（`ssh_read_file` /
`ssh_write_file`）正常。

### 31.1 根因（两条独立缺陷叠加）

1. **OS 探测误判**。`detectRemoteOs()` 先问 `uname -s`，只在输出里含 `Windows` 时才排除 POSIX。
   该机器 PATH 里有 Git for Windows 的 `uname.exe`，`uname -s` 成功返回 `MINGW64_NT-10.0-22000`，
   于是 Windows 远端被判成 POSIX，`executeCommand` 走进 POSIX 分支，发出
   `'env' 'CI=true' ... 'cmd.exe' -l -c 'cd -- "$1" && eval "$2"' ...`：
   cmd 不认识 `env` → 报错；`'echo hello'` 被 cmd 当成「程序名带引号」的字面命令 → exitCode 1、
   stdout 为空；而 `'echo ok & whoami & echo %date%'` 里带 `&`，cmd 照样按分隔符拆开执行 ——
   这正是「只有 `&` 链能用」和「末尾多一个 `'`」的来源。
2. **Windows 命令行拼装错误**。即便判定正确，原来的
   `cmd.exe /d /s /c "cd /d \"%~1\" 2>nul & ($command)" "$workingDir"` 仍然坏：
   - `%~1` 只在**批处理文件**里展开，`cmd /c` 的命令行里是字面量，`cd /d "%~1"` 必然失败，
     命令实际跑在 sshd 的默认目录；
   - 位置参数与内层引号在 `/s` 下解析混乱；
   - `(命令)` 包裹会让命令里出现 `)` 时报「此时不应有 )」。

用 `CreateProcess(模拟 sshd 的 cmd /c)` 在真机复现确认：现状写法 exitCode 1、
`此时不应有 " "C:/Users/77505。`；新写法把 `echo hello` / `whoami` / `ver` / `echo ok & whoami` /
`C:/Program Files` 工作目录 / `echo ok & whoami & echo %date%` 全部跑通（exitCode 0、输出正确、无多余引号）。

### 31.2 改动

| 文件 | 改动 |
|---|---|
| `ssh/SshConnection.kt` | `detectRemoteOs()` 改为「先 `cmd /c ver`，再 `uname -s`」，结论交给纯函数 `classifyRemoteOs`；并把原始探测结果打进日志（判错 OS 的后果很隐蔽） |
| `ssh/SshRemotePath.kt` | 新增 `classifyRemoteOs(unameOutput, verOutput)`；新增 `isWindowsRemote(remoteDir, detectedOs)`（**路径形态优先**）；新增 `windowsCommandLine(workingDir, command)` |
| `ssh/SshWorkspaceBackend.kt` | Windows 分支改调 `windowsCommandLine`，判据改走 `isWindowsRemote` |
| `workspace/build.gradle.kts` | 打开 `testOptions.unitTests.isReturnDefaultValues`（JVM 单测里 `android.util.Log` 不 mock 会抛） |
| `ssh/SshRemoteCommandTest.kt`（新） | 9 个单测：探测优先级、失败回退、路径优先判据、命令行引号/`%~1`/括号/空格路径 |
| `ssh/PosixTestShell.kt` | 测试服务器把 `cmd /c ver` 按「命令不存在」失败返回，否则 Windows 宿主上 `sh.exe` 真能跑 `cmd.exe`，会把这台 POSIX 测试服务器判成 Windows |

### 31.2.1 第二轮：真机复测仍失败的修正

第一轮只改了探测顺序，用户装包复测后现象**完全没变**（`env` 报错照旧、单命令仍 exitCode 1）。

排查确认 APK 里确实是新代码（dex 中 `cd /d ""` 存在、`%~1` 已消失），说明命令根本没走 Windows 分支 ——
即 `remoteOs` 在运行时仍是 POSIX。`detectRemoteOs` 用 `runCatching` 包着两条探测命令，
任何一步抛异常都会被吞掉并退回 POSIX，这条逃生路径不可见、也不该成为正确性的唯一依据。

改为**路径形态优先**：Windows 工作区的 `remoteDir` 必然是盘符或 UNC 路径，
`isWindowsRemotePath()` 不依赖任何远端命令，且与 SFTP 侧 `layoutOf` / `resolve` 用的是同一判据 ——
这正好解释了为什么「文件工具一直正常、命令却全挂」。探测结果只在路径看不出来时兜底。

### 31.2.2 第三轮：路径形态判据本身漏掉了 SFTP 形式

第二轮复测失败，日志给出决定性证据：

```
remote OS probe: os=POSIX, ver=exit=1 out=, uname=exit=1 out=
```

`cmd /c ver` 与 `uname -s` 在目标机上**都** exit=1、输出为空（sshd 的默认 shell 既不是 cmd
也不是 sh）。于是判定完全落在路径形态上，而它同样没命中 —— `remoteDir` 实际存的是
**`/C:/Users/77505`**（OpenSSH for Windows 的 SFTP 形式，带前导斜杠），
而正则写的是 `^[A-Za-z]:[/\\]`，锚定在开头，漏掉了前导斜杠。

修法（两处必须同时改）：

1. `WINDOWS_DRIVE_PATH` 改为 `^/?[A-Za-z]:[/\\]`，认带前导斜杠的盘符形式。
2. `normalizeWindowsAbsolute` 改为**跟随输入**保留前导斜杠，否则 `/C:/Users/77505` 会被
   改写成 `C:/Users/77505`，把原本正常的 SFTP 路径弄坏；给 cmd 用的盘符形式由
   `toShellPath` 单独剥掉前导斜杠（UNC 的 `//server/share` 保持原样）。

第 2 点不止是洁癖，实测过：`cd /d "/C:/Users/77505"` **不报错但也不切换**（静默失败，
命令跑在 sshd 的默认目录，`cd` 回显的是 `C:/Users/77505/AppData/Local/Temp/...`），
所以剥前导斜杠是必需的。

### 31.2.3 第四轮：SFTP 写非 C 盘失败（`normalizeWindowsAbsolute` 形式不统一）

用户反馈 AI 能读 C 盘、写 C 盘，但写 D 盘只能「先写 C 盘再移动」。

用 JSch 2.28.8 直连本机 OpenSSH for Windows 实测（`remoteDir = /C:/Users/77505`）：

```
put("D:/x")   → SSH_FX_NO_SUCH_FILE
put("/D:/x")  → OK，落到 /D:/
realpath("C:/Users/77505") → /C:/Users/77505/C:/Users/77505   ← 双重拼接
```

JSch **不会**自动补前导斜杠，`"D:/x"` 被当相对路径拼到 `pwd()` 之后。而当时
`normalizeWindowsAbsolute` 是「跟随输入」：`resolve()` 收到 AI 给的 `D:/x`，
输入不带斜杠就产出 `D:/x`，于是 `mkdirs("D:/x")` 内部补斜杠在 D 盘建了目录，
`put("D:/x")` 却写到 `C:/Users/me/D:/x`（不存在）→ 失败。
C 盘之所以正常，是因为 `remoteDir` 恰好存成 `/C:/Users/77505`（带斜杠），全链路一致。

修法：`normalizeWindowsAbsolute` 不再跟随输入，**一律产出 `/X:/...` 的 SFTP 绝对形式**；
cmd 需要的盘符形式由 `toShellPath` 剥掉。这样两条分支（AI 直接给盘符路径、相对路径拼到
`remoteDir`）产出的形式一致。

排查弯路记一笔：先用 paramiko 测，`put("D:/x")` 却成功了——paramiko 会自动补斜杠，
不能代表 JSch 的行为。换成项目实际使用的 JSch 才复现。

### 31.3 验证

| 命令 | 结果 |
|---|---|
| `:workspace:testDebugUnitTest` | 60 个测试全部通过（含新增 12 个），13 个按平台跳过 |
| `spotlessApply` | 通过 |
| `assembleGithubRelease` | 通过（R8 / lintVital / baseline profile 均正常，无新增告警） |

第一轮（只改探测顺序）、第二轮（路径形态优先但正则漏了前导斜杠）都真机复测失败，见 31.2.1 / 31.2.2；
第三轮修正后需再次安装确认。排查时看日志里 `remote OS probe: os=...` 与 `remoteDir` 形态是否一致。

---

## 32. 更新提示与消息复制（2026-12-10）

### 32.1 更新提示收起为一行

`UpdateCard` 原先在侧栏抽屉里直接把整段 `changelog` 用 `MarkdownBlock` 渲染出来（最多 200dp），
占掉侧栏很大一块。「新版本发现」是个低频提示，不需要常驻大段内容。

改为收起状态只有一行「New version found x.y.z」+ 关闭按钮，点整行才弹出原有的详情底部弹窗
（版本号、发布日期、changelog、下载项），与上游原版「点开才看详情」的交互一致。

### 32.2 关闭状态改为进程级（修 Activity 变化后重复提示）

原实现：

```kotlin
var dismissed by remember { mutableStateOf(false) }
```

`remember` 只活在单个 composition 里。`ChatVM` 随 Activity 重建而重建
（旋转、深色模式切换、分屏、从后台回来），侧栏也会重新组合，`dismissed` 随之丢失，
于是用户已经关掉的更新提示又冒出来。

修法：把关闭状态放到 `UpdateChecker`（Koin `single`，进程级）：

- `dismissedVersions: StateFlow<Set<String>>` + `dismissVersion()` + `clearDismissedVersions()`
- `UpdateCard` 通过 `vm.dismissedUpdateVersions` 订阅，按版本号判断
- 按版本号而非布尔值记录：关掉 3.5.0 后若出现 3.6.0 仍会提示

生命周期因此是「关一次 → 直到应用进程重启前都不再提示」。设置页的「立即恢复更新提示」
会调用 `clearDismissedVersions()`，避免恢复后卡片仍被旧记录挡住，只能重启才生效。

### 32.3 复制消息带上工具调用

复制按钮走 `UIMessage.toText()`，它只拼 `UIMessagePart.Text`，工具调用被静默丢掉，
于是「导出里有工具调用、复制出来没有」。

新增 `UIMessage.toMarkdown(includeReasoning)`（`utils/MessageMarkdown.kt`），
把导出 `buildMarkdownExport` 里逐 part 的渲染逻辑抽出来，导出与复制共用：
工具名、Call ID、Input JSON、Output 全部进剪贴板，推理默认包含（与导出默认一致）。
导出函数因此从 145 行缩到约 20 行。

`toText()` 语义保持不变——它被摘要、记忆整理、翻译、子代理等十几处内部逻辑复用。

复制面板的预览也改用同一个渲染，否则「只有工具调用、没有正文」的消息会误报「没有可复制的文本」。

### 32.4 验证

| 命令 | 结果 |
|---|---|
| `:app:testGithubDebugUnitTest --tests "me.rerere.rikkahub.utils.*"` | 76 个通过（含新增 6 个） |
| `:workspace:testDebugUnitTest` | 60 个通过 |
| `spotlessApply` | 通过 |
| `assembleGithubRelease` | 通过 |

新增测试：`UpdateCheckerDismissTest`（关闭状态跨多次读取保持、按版本区分）、
`MessageMarkdownTest`（工具调用出现在文本里、推理开关、纯文本不变）。

注：`SettingsStoreTest` / `ProviderAccountManagerTest` 在 Windows 上有既有的 DataStore
`atomicMoveTo` 失败（文档 30.6 节记录过），与本次改动无关。
---

## 33. HTTP 524 纳入自动重试（2026-12-11）

### 33.1 只加状态码是不够的

前一版给 `isRetryableFailure` 加了 429/5xx 等状态码识别，但只在异常**文案**里匹配数字
（`Regex("""\b(429|500|502|503|504)\b""")`）。把 524 加进这个正则看似就完事了，实际无效：

Cloudflare 的 524（源站处理超时）返回的是**HTML 错误页**，不是 JSON。四个 provider 的
`onFailure` 里原来都是：

```kotlin
val bodyElement = Json.parseToJsonElement(bodyRaw)   // HTML 在这里抛异常
exception = bodyElement.parseErrorDetail(response.code)
// ...
} catch (e: Throwable) {
    Log.w(TAG, "onFailure: failed to parse from $bodyRaw")   // response.code 就此丢失
}
```

`Json.parseToJsonElement` 对 HTML 抛异常，直接落进 catch，`response.code` 一个字节都没留下来，
重试判定看到的仍是一条普通 `Throwable`。所以必须让**状态码在解析失败时也不丢**。

### 33.2 改法

1. `ErrorParser.kt` 新增 `String?.toHttpException(httpCode)`：
   - 能当 JSON 解析 → 走原 `parseErrorDetail`，保留 provider 的错误结构；
   - 解析失败 → 退回 `rawErrorBody`，剥掉 HTML 标签、压缩空白、截断到 160 字符，并带上
     `(HTTP 524)` 后缀；
   - 响应体为空 → 返回 `null`，调用方保留原异常（连接层的 `IOException` 本身可重试，
     不能被一个没有状态码的新异常覆盖掉）。
2. 四处 `onFailure`（openai 的 ChatCompletions/Response、claude、google）统一改成
   `exception = bodyRaw.toHttpException(response?.code) ?: exception`，删掉各自的 try/catch 解析分支。
3. `isRetryableFailure` 先走结构化判断：遍历 cause 链找 `HttpException.httpCode`，
   命中 `RETRYABLE_CODES`（429/500/502/503/504/**524**）即重试；再退回原有的文案匹配，
   正则补上 524，并加 "a timeout occurred" 这条 524 错误页特有的措辞兜底。

### 33.3 副作用

`HttpException` 现在也用于「响应体不是 JSON」的情况，界面文案会变成 HTML 页标题的纯文本
（如 `... 524: A timeout occurred (HTTP 524)`），比之前只显示 `failed to parse` 更有信息量。

### 33.4 验证

| 命令 | 结果 |
|---|---|
| `:ai:testDebugUnitTest --tests RetryTest --tests ErrorParserTest` | 16 个通过（新增 5 个） |
| `spotlessCheck` | 见下文 |

新增测试覆盖：纯状态码 524（文案无数字）、524 包在别的原因里、400 不重试、
HTML 错误页保住状态码、空响应体返回 null、JSON 仍走结构化解析。

按要求本次未跑 APK 构建。

---

## 34. MCP 详情页「启用」开关即时生效（2026-12-11）

### 34.1 现象

开启「动态工具」后，在设置 → MCP 详情页关掉某台服务器的「启用」开关，
已经使用过该服务器的对话仍能连上、仍能调用它的工具。

### 34.2 排查结论

下发与连接链路本来就是对的：

- `McpManager.init` 订阅 `settingsFlow.mcpServers`，变化后走 `McpSessionRegistry.reconcile`；
- `reconcile` 把 `enable == false` 的服务器从 `sessions` 移除、`closeSession` 并清状态；
- 下一轮 `runTurn` → `ChatRequestFactory.createContext` → `ChatToolFactory.createDynamicTools`
  → `McpManager.getAllAvailableTools`，过滤条件是
  `server.commonOptions.enable && (includeAll || server.id in assistant.mcpServers)`。
  动态工具只让 `includeAll` 为真（忽略会话抽屉选择），**不绕过 `enable`**。

真正的问题在 UI：详情页把 `enable` / `name` / `headers` 都只写进页面内的 `draft`，
要按底部悬浮工具栏的「保存」才提交；离开页面时草稿静默丢弃、也没有未保存提示。
而同页 Tools 标签下的工具开关却是立即写回设置的。两种交互混在一起，
用户以为「开关一关就生效」，实际什么都没提交。

### 34.3 改法

只改 `SettingMcpDetailPage.kt`：

- 新增 `onEnableChange(Boolean)`：直接 `vm.updateSettings`，按 id 找到服务器并用
  `server.clone(commonOptions = server.commonOptions.copy(enable = enabled))` 合并，
  这样不会覆盖后台同步刚写回的工具列表与 OAuth 状态；
- 同步页面 `draft` 的 `enable`，否则开关会显示回旧状态；
- `name` / `headers` 仍走「保存」，避免边输入名字边触发重连。

`McpBasicSettingsTab` 与 `McpCommonOptionsConfigure` 各增加一个 `onEnableChange` 参数，
开关的 `onCheckedChange` 由内联 `copy` 改为调用它。

### 34.4 行为变化

- 关闭服务器：`reconcile` 立即断开并移除 session，当前与后续对话都不再拿到该服务器的工具。
- 关闭后若仍有该服务器未执行的工具调用，`callTool` 返回
  `MCP client ... is not connected` 的文本给模型，不会静默成功。
- 打开服务器：立即触发连接与工具同步，无需再点保存。

### 34.5 验证

| 命令 | 结果 |
|---|---|
| `:app:compileGithubDebugKotlin` | 通过 |
| `spotlessCheck` | 通过 |

本次为纯 Compose 状态/回调改动，该页面无既有单测；未跑 APK 构建与设备实测。

---

## 35. `read_file` 增加读取大小上限与超限处理（2026-12-12）

### 35.1 动机

`read_file` 原先只有一个硬编码的 8MB 上限（`MAX_READ_FILE_BYTES`），超限直接抛错。
用户既不能调低（省 token）也不能调高，且图片与文本走同一条判断，体验割裂。
现在把它做成设置项，三套工作区（本地、Linux/PRoot、SSH）共用同一份配置。

### 35.2 新增设置

| 字段 / key | 类型 | 说明 |
|---|---|---|
| `readFileLimitBytes` / `read_file_limit_bytes` | `Long` | 单个文件上限，默认 128 KiB，`-1` 表示不限制 |
| `readFileOverflowBehavior` / `read_file_overflow_behavior` | 枚举 | `REPORT_ONLY`（默认）只回报大小；`TRUNCATE` 发送前 N 字节 |

- 档位常量 `READ_FILE_LIMIT_BYTES_OPTIONS`：128K / 256K / 512K / 1M / 不限制。
- 在本轮修改中移除了 2MB、4MB、8MB 三档，因为 8MB 与硬上限重复，中间的档位没有实际使用场景。
- `SettingsFields` 里的枚举解码对认不出的值回落到 `REPORT_ONLY`，避免旧备份反序列化失败。

### 35.3 行为

- 文本未超上限：照旧返回全文；仍受 8MB 这条不可调的保护线约束（防 OOM）。
- 文本超上限且 `REPORT_ONLY`：返回 `omitted=true` + `sizeBytes` + 一句提示。
- 文本超上限且 `TRUNCATE`：返回 `text` + `truncated=true` + `totalBytes`。
- 图片是二进制，截断无意义：超限一律只回报大小。
- 远端（SSH）读取改用 `head -c N -- <path>` 只取前缀，避免把大文件整个拉回本地；
  不再走 `backend.readText`，因为后者有独立的 512KB 上限，会把用户调高的阈值卡住。

### 35.4 改动文件

| 文件 | 改动 |
|---|---|
| `data/datastore/Settings.kt` | 新增常量、档位列表、`ReadFileOverflowBehavior` 枚举与两个字段 |
| `data/datastore/SettingsFields.kt` | 两个字段的编解码 |
| `data/datastore/PreferencesStore.kt` | `longPreferencesKey` / `stringPreferencesKey` |
| `data/ai/tools/WorkspaceTools.kt` | `ReadOutcome`、`readTextPrefix`、`readRemoteTextPrefix`、描述文案 |
| `data/ai/tools/local/LocalTools.kt` | 三处 `WorkspaceToolContext` 传入新字段 |
| `ui/pages/setting/SettingToolsPage.kt` | 两个选项 `item` 与对应弹窗 |
| `ui/pages/setting/SettingSearchIndex.kt` | 两条搜索索引 |
| `res/values*/strings.xml` | 12 条字符串 |

### 35.5 验证

| 命令 | 结果 |
|---|---|
| `:app:compileGithubDebugKotlin` | 通过 |
| `assembleGithubRelease` | 通过（4分36秒） |

未做设备实测；该路径无既有单测。

---

## 36. `search_tools` 提示词与设置页同源（2026-12-12）

### 36.1 问题

`ToolPromptCatalog.kt` 里 `search_tools` 的 `defaultSystemPrompt` 写着动态工具最关键的两条规则：

```
- Never call a tool that is not in your tool list directly; search for it first.
- Never tell the user a capability is unavailable before searching.
```

但这段文字**运行时从未生效**：

- `TOOL_PROMPT_ENTRIES` 只被 `SettingSearchIndex` 与 `SettingToolPromptsPage` 引用，运行时没人读；
- 真正下发的 `createSearchToolsTool` 里 `systemPrompt` 兜底是 `{ _, _ -> "" }`；
- 设置页编辑页保存时 `withOverride(value, default)` 在相等时删除 key，所以「原样保存」也不会写入 override。

结果：用户看到的是完整规则，实际下发的是空串。

### 36.2 改法

把两份文案抽成 `ToolPromptCatalog.kt` 里的共享常量，运行时与设置页都引用它们：

| 常量 | 内容 |
|---|---|
| `DEFAULT_SEARCH_TOOLS_DESCRIPTION` | 触发条件；新增「用户点名了不在列表里的工具」为第一条 |
| `DEFAULT_SEARCH_TOOLS_SYSTEM_PROMPT` | `**Dynamic tools**` 段，含「未知工具不是能力缺失」这条主规则 |

`DynamicToolEntries.createSearchToolsTool`：

- `description = overlays.description(...) ?: DEFAULT_SEARCH_TOOLS_DESCRIPTION`
- `systemPrompt = overlays.systemPrompt(...) ?: { _, _ -> DEFAULT_SEARCH_TOOLS_SYSTEM_PROMPT }`

### 36.3 规则内容

新增的核心一条（只覆盖「模型收到未知工具名」这一场景）：

```
- A tool you were not given is not a missing capability: it is most likely in the dynamic tool
  index. If the user names a tool, or the task needs one you do not have, call `search_tools`
  with that exact name first, then `call_tool` with the result.
- Only report a tool as unavailable after `search_tools` returns no match or `call_tool` actually fails.
```

`AgentLoop` 里 `Tool ${name} not found` 的裸错误文案未改（那是「模型已经调用失败」的事后路径，
不属于本次要处理的场景）。

### 36.4 验证

| 命令 | 结果 |
|---|---|
| `:app:compileGithubDebugKotlin` | 通过 |
| `assembleGithubRelease` | 通过 |

---

## 37. 调研留存：插件中心与 Android 6 兼容性（2026-12-12）

两份只做调查、不改代码的文档：

| 文档 | 结论 |
|---|---|
| `docs/plugin-center-and-dynamic-native-loading.md` | 上游无插件机制；issue #1324 仍 open。插件载体有三条路线（QuickJS / 签名 JSON / DEX）。动态加载 `.so` 只能走 `System.load()`，不能 `execve` |
| `docs/android6-api23-compatibility.md` | 不支持 API 23。上游及绝大多数 fork 为 `minSdk 26`，本仓库 24 已是最低的 Android 分支；降到 23 的阻塞来自依赖生态 |
