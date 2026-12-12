# 插件中心调研与动态加载 .so 方案

> 状态：**调研记录，暂不实施**。本文结论来自 2026-12-12 对上游 846 个 fork 与相关独立二改仓库的实测核查，
> 以及 AOSP / Android 官方文档的源码级确认。动态加载 `.so` 计划在后续版本再做，本文作为前置研究留存。
>
> 所有"证据"都标注了来源（文件路径、行号或提交），便于将来复核时直接定位。

---

## 1. 结论速览

- **上游没有插件机制**。`rikkahub/rikkahub` master 里没有任何 plugin 业务代码，最接近的只有 Skills
  （`app/src/main/assets/builtin_skills/` 随 APK 打包 + `filesDir/skills` 用户目录，纯 Markdown，无代码执行）。
- 上游 issue [#1324](https://github.com/rikkahub/rikkahub/issues/1324)
  「支持模块化插件架构，允许用户自主开发并导入插件」2026-06-15 提出，至今 **open**，3 条评论附议。
- 想做插件中心，**真正的分叉点不是 UI，而是先定插件载体**：
  - 解包目录 + QuickJS（橘瓣 / Tuzi 路线）——插件作者最容易接受；
  - 签名 JSON + 无代码执行（ZionChat-Z 路线）——最安全；
  - DEX 插件（wasd2000xl / hfhfhfokak 路线）——能力最强，但要求开发者用 Android 工具链。
- **动态加载 `.so` 在技术上可行，但只能走 `System.load()`，不能走 `execve`**；细节见第 5 节。

---

## 2. 调研方法（便于复现）

只看 `GET /repos/rikkahub/rikkahub/forks` **会漏掉一半**——大量二改把自己标成独立仓库。实际做法是两条路并用：

```bash
# 路径一：全量 fork 差异扫描
gh api --paginate "repos/rikkahub/rikkahub/forks?per_page=100&sort=newest" \
  --jq '.[] | [.full_name, .default_branch, .pushed_at, .created_at, (.stargazers_count|tostring)] | @tsv'
# 对每个 fork 算差异，只保留有自定义提交的
gh api "repos/rikkahub/rikkahub/compare/master...${owner}:${branch}" \
  --jq '"\(.ahead_by)\t\(.behind_by)"'
# 再抓文件树找 plugin/market 相关路径
gh api "repos/${full}/git/trees/${br}?recursive=1" --jq '.tree[].path'
```

```bash
# 路径二：代码搜索补漏（独立仓库只能靠这个）
gh api -X GET search/code -f q='"插件中心" rikkahub' --jq '.items[] | .path'
gh api -X GET search/code -f q='"PluginMarketPage"' -f per_page=30
```

实测统计：

| 指标 | 数量 |
|---|---|
| GitHub 公开 fork 总数 | 846 |
| 有自定义提交（ahead > 0） | 235 |
| 纯镜像（0 提交） | 611 |
| 文件树中含插件相关路径 | 6（fork 网络内） |
| 通过代码搜索额外发现 | 6+（fork 网络外） |

> 注意：`forks.tsv` 里 611 个是 0 提交纯镜像；反过来，橘瓣、Orbis、ZionChat-Z、Mulin、
> rikkahub-plugins 都**不在** fork 网络里。

---

## 3. 插件中心 / 插件市场项目清单

### 3.1 字面叫「插件中心」的只有一家

| 项目 | 性质 | 证据 |
|---|---|---|
| **king0929zion/ZionChat-Z**（1★） | 独立仓库二改 | `ui/pages/setting/SettingPluginsPage.kt` 注释即「插件中心」，三分区 Enabled / Plugin Store / Installed；`PluginStorePage.kt` 标题「Plugin Store」；提交 `v0.0.93`「插件中心重构 + 商店 + 空调红外遥控插件」 |

### 3.2 有插件市场 / 商店的

| 项目 | 性质 | 关键证据 |
|---|---|---|
| **123456789zws/rikkahub-apk** | fork（parent `mrliumdfkk/rikkahub-apk`，真实作者 995fuviokd-crypto） | 功能最全。`ui/pages/extensions/plugin/PluginMarketPage.kt` 注释写明四 Tab：已安装 / 市场(官方+社区合并) / DSH / 酒馆；配 `PluginMarketVM` + 4 个 Tab 页 + `PluginMarketDialogs`；数据源 `PluginMarketDataSource` / `CommunityMarketDataSource` / `DshMarketDataSource` / `TavernMarketDataSource` / `GitHubPluginAPI`；运行时 `data/plugin/Cordis*`（QuickJS）+ `DshPluginAdapter` + `OpenAIPluginAdapter` |
| ↳ 配套索引仓库 **995fuviokd-crypto/plugin-market** | 独立仓库（4★） | README 自称「RikkaHub 官方插件索引」。`plugins.json`（已上架）+ `submissions.json`（审核队列）+ `plugins-src/`；另有 `tavern.json.gz`（19MB 酒馆卡索引） |
| **AZHi-xinxin/Orbis**（199★） | 独立仓库（namespace 仍是 `me.rerere.rikkahub`） | `ui/pages/orbis/market/CreationMarketPage.kt` 里 `kind=="plugin"` 时标题直接是「插件市场」；`PluginLibraryPage`「插件库」；`data/orbis/plugins/*` 完整沙箱/打包/仓库/原生桥。走自建服务端 + 账号体系 |
| **Zer0Qing/Mulin**（115★，已改包名 `io.zer0.muse`） | 独立二改 | `data/plugin/market/` 一整套：`PluginCatalog*`、`PluginDownloadClient`、`PluginMarketInstaller/Versions/TrustRoots`、`PluginSubmissionPreparer/Receipts`、`PluginMarketToolGateway`；另有 `McpMarketDirectory` 与 `.github/ISSUE_TEMPLATE/plugin-submission.yml` |
| **Vicyalis/Air-Ko**（0★） | 独立二改 | `assets/plugin_store/*.json` 内置商店条目 + `ui/pages/extensions/plugins/PluginsPage.kt`（`plugins_page_title` / `plugins_install_*`） |
| **yuh-G/rikkahub-desktop**（293★） | fork 但历史被改写（与上游无共同祖先），**PC/Bun 端非 Android** | `pc-server/engines/plugin-market.ts`：npm-registry + catalog 两种市场源、10 分钟缓存、搜索/详情/刷新；配套 `plugin-installer.ts` / `plugin-updates.ts` / `plugin-audit.ts`。README 写「Plugins from the Pi package ecosystem, with custom marketplace sources」 |

### 3.3 有完整插件框架但无在线市场

| 项目 | 性质 | 载体与运行时 |
|---|---|---|
| **sue1231513/orangechat（橘瓣，464★）** | 独立仓库 | QuickJS 沙箱。`plugin/{loader,manager,model,provider,scanner,repository,ui,webview}`，`PluginManagePage` / `PluginDetailPage` / `PluginUIDeclarativePage`(48KB) / `PluginWebViewPage`，附 `PLUGINS_GUIDE.md` 与 `plugins/example/weather`。文档明写「开发者不提供插件市场审核」——只有「导入 ZIP」 |
| ↳ 橘瓣派生系 | 多个独立仓库 | `MiaoWuNYA/rikkahub-sillytavern-android`(288★，加 RAG/酒馆/`PluginProviderRegistry`/`PluginMiniAppPage`)、`X1ESJ/orangechat-plus`、`water1014/OrangeChat-NAI`、`Xiaoyun0629/emyth`、`jiacimu-droid/lulu-phone`、`xiaosui-source/rikkagu`、`ran901/orangechat901`、`gy2021210293-bit/orangechat-public` 等（搜「插件管理器」可命中十余个同源仓库，都保留 `设计→插件市场` 那段免责声明） |
| **100000456/rikkahub（Tuzi，0★）** | fork | 把橘瓣插件系统移植回上游结构，代码组织最干净，适合直接对照。`plugin/{data,di,loader,manager,model,provider,repository,scanner,ui,webview}`，`PluginManifest`(manifest.json)、`PluginSandbox`(QuickJS)、`PluginToolProvider`、`MusicPlayerService`/`PomodoroTimerService`。README 写「计划继续移植：插件系统、工作流、记忆库」 |
| **Fantasycvh/RikkaHub-Neomix**（9★，ahead 2207） | fork | 自研另一套。`data/plugin/{PluginContracts,BuiltInPlugins,DataStorePluginStateStore}` + `data/plugin/js/`（`JsPluginRuntime`/`JsPluginInstaller`(URL 安装,512KB 上限)/`JsPluginStore`/`JsPluginTools`/`PluginKeyValueStore`）+ `rules/`（`JsonRulePlugin`+`RuleEngine`）+ `net/`（`PluginHttpGateway`+`UrlPolicy`）+ `revision/`（预检、版本回退、WebView JS 语法校验）；UI 是 `ui/pages/plugins/{PluginsPage,PluginDetailPage,PluginEditorPage}`。注意 commit 写「QuickJS 插件系统确定不做」，但 `JsPluginRuntime` 实际是 **WebView + `@JavascriptInterface`**（`addJavascriptInterface(Bridge(this), "RikkaHost")`），不是 QuickJS |
| **wasd2000xl-fork/rikkahub-pluggable** | fork | 同一套「插件化分支」原型：独立 `plugin-api` 模块（`RikkaPlugin`/`PluginContext`/`PluginHost` + `capability/Permission` + 10 个 `extension/*`）+ `SettingPluginPage` + `docs/PLUGIN_DEV_GUIDE.md` + `plans/phase1..4`。属规划期 |
| ↳ **I-i-I-iIi-I-i-I/rikkahuy** | fork | 与上者是同一套（`plugin-api` + `plans/`），文件树一致 |
| **hfhfhfokak/rikkahub** | fork | 分发形式独特：仓库里只有一个 1300 行 `rikkahub-plugins.patch`，给上游打补丁引入 `plugin/PluginManager`、`PluginTransformers`、Java 版 `plugin/api`（`RikkaPlugin`/`PluginTool`/`PluginToolHandler`）、`SettingPluginPage` 和 `plugin-sdk/`（`build-plugin.sh` + Java 示例插件） |
| **liziao-sudo/rikkahub** | fork | `data/ai/{PluginManager,PluginTools,PluginCommunity}.kt`：DSH 风格 JS 插件 + `list_community_plugins` 工具（拉 GitHub `topic:dsh-plugin` 社区清单）+ AI 用 `write_plugin` 自我生成插件 |
| **mapleluvr/rikkahub-plugins** | 独立仓库 | 「RikkaHub Plugin Host」，QuickJS 插件平台 + `patches/rikka-github/` 可重放补丁 + `sdk/plugin`（TypeScript SDK，`create/publish/release`）+ `PluginGitHubInstaller`。安全模型最完整（见 4.4） |
| **2997669349awa-blip/LiquidHub**（7★） | fork | 当前只剩「可插拔音乐源插件」（manifest.json + index.js）。历史提交 `773888a38`/`18ff1894b` 里做过「更多功能(DSH服务+**插件市场**)」和「已安装插件」（`SettingMorePage.kt`、`SettingProPage.kt`），但这两个文件在现在的 master 里**已被删除** |

### 3.4 「类似中心」但非插件

| 项目 | 说明 |
|---|---|
| **zi-shu/FranHub** | `data/api/TavernMarket.kt` 拉 `995fuviokd-crypto/plugin-market/tavern.json.gz` 做「酒馆角色卡市场」（4 个代理镜像回退 + 24h 落盘缓存）。**是角色卡不是插件** |
| **AZHi-xinxin/Orbis** | 同一市场还管贴纸 / 主题 / 素材包（`kind` = sticker / asset_pack / theme / plugin） |
| 本地这份 **AcE77505/rikkahub** | 无插件代码。只有 `build-logic/*ConventionPlugin.kt`（Gradle 约定插件，与业务无关）；现有扩展是上游的 Skills 导入 + MCP + Workspace |

### 3.5 参考优先级建议

1. **rikkahub-apk** —— 市场四 Tab + 三数据源 + 审核索引仓库，架构最完整。
2. **ZionChat-Z** —— 三分区插件中心 + MCP 商店，UI 最简洁、最贴 Material 3。
3. **橘瓣 / Tuzi** —— QuickJS 沙箱 + manifest + 声明式 UI，插件能力最深；**Tuzi 已按上游包结构重排，移植成本最低**。
4. **Neomix** —— 能力授权粒度 + 插件版本回退，安全模型最好。

---

## 4. 插件最终以何种形式安装到设备

**没有一家把插件做成 APK 动态安装（`PackageInstaller`）**。最终形态只有五类：外部存储解包目录、应用私有目录解包目录、单文件 JSON/JS、编译进 APK 的原生类、不落地文件的配置项。

### 4.1 总表

| 项目 | 插件载体 | 最终落盘位置 | 运行时 | 完整性 / 安全 |
|---|---|---|---|---|
| 橘瓣 orangechat | ZIP（`manifest.json` + `main.js` + 资源） | `/storage/emulated/0/Orangechat/plugins/<id>/`（**外部存储**，需 MANAGE_EXTERNAL_STORAGE） | QuickJS `com.whl.quickjs.wrapper` | 装完自算 checksum 写 `.integrity` |
| 100000456 Tuzi | 同上 | 同上（常量直接沿用 `Orangechat/plugins`） | 同上 | 同上 |
| 123456789zws/rikkahub-apk | ZIP（根目录 `plugin.json` + script/web 资源） | `filesDir/plugins/<id>/`（与 `filesDir/skills` 隔开） | QuickJS（`ScriptRuntime`） | staging→backup 原子替换；`FileObserver` 监听目录做热重载 |
| Neomix | 纯文本定义（JS 源码字符串 / JSON 规则） | **DataStore** `js_plugins` 单 key 的 JSON 数组 | **WebView** + `@JavascriptInterface` | 能力逐项授权、修订历史可回退 |
| Orbis | 包内嵌 JS 代码（tool/event 的 `code` 字段） | `filesDir/orbis-plugins/<owner>/`；授权在 `noBackupFilesDir/personal-plugin-grants/<owner>` | **isolatedProcess Service** 里跑 JS | 宿主 broker，无 Context 泄漏给 JS |
| Mulin | ZIP（`manifest.json`+`main.js`+`ui/*.json`+`assets/`） | `filesDir/plugins/<id>/` + `plugin_registry.json` + `plugin_configs.json` + `plugin_versions/` | **Node**（`NodePluginEngine`） | ECDSA 签名 + 目录信任根 + sha256 三阶段确认 |
| Air-Ko | 单个 JSON 文件 | `filesDir/plugins/<id>.json` | 声明式（prompt/actions） | — |
| wasd / rikkahuy | **APK / dex / jar / zip** | `filesDir/plugins/installed/<id>.<ext>` | **`DexClassLoader`** 隔离 | 插件 API 走编译期 `plugin-api` 模块 |
| hfhfhfokak | ZIP（内含 `classes.dex`）→ 重组成 `code.jar` | `filesDir/plugins/<id>/code.jar`（`setReadOnly`）+ `state.json` | **`DexClassLoader`** | jar 设为只读 |
| liziao-sudo | 单个 `.js` 文件 | `filesDir/plugins/<name>.js` | QuickJS，AI 用 `write_plugin` 自己写文件 | 无 |
| mapleluvr | `.rikkaplug`（有界 ZIP，≤4MiB / 128 文件） | **`noBackupFilesDir/plugin-host`**，包按 SHA-256 寻址 | isolatedProcess 里的 QuickJS | ZIP 原字节哈希 + `PackageLease`(issuerId/epoch) |
| ZionChat-Z | **无文件** | 写进 `settings.mcpServers`（`StreamableHTTPServer`）+ `PluginSettings` DataStore | 远程 MCP | — |

### 4.2 几个要点

**橘瓣 / Tuzi：插件就是外部存储里的一个普通文件夹**

`PluginScanner` 常量 `PLUGINS_DIR = "Orangechat/plugins"`，根目录取 `Environment.getExternalStorageDirectory()`。
导入流程：解压到 `cacheDir/plugin_preview_*` → 校验 `manifest.json` 与入口文件 → `copyRecursively` 到
`pluginsDir/<id>` → 写 `.integrity`。

> ⚠️ Tuzi 是整体移植，连 `Orangechat` 这个目录名都没改，所以两个应用的插件目录是同一路径，
> 同设备装两个会冲突。
>
> ⚠️ 橘瓣 README 列了 7 个「内置插件」，但仓库 `assets/` 下**没有**任何插件，全仓库只有
> `plugins/example/weather` 一个示例——内置插件并不随 APK 走，用户仍需手动导入 ZIP。

**rikkahub-apk：唯一四源合流 + 原子安装**

`PluginManager.kt` 类注释直接写明「插件以 zip 包形式安装，包内根目录必须有 `plugin.json`，
安装目录为 `filesDir/plugins/<pluginId>/`」。`installZip` 走 staging → backup → 替换 target → 失败回滚，
是这批里唯一做了安装事务的。市场入口对应四种载荷：官方 `plugin-market`（`plugins.json` + zip）、
社区源、DSH（`awesome-dsh-plugin` 的 feed，优先 tarball/npm 直链，其次把 GitHub 仓库转成插件 zip）、
酒馆（`tavern.json.gz`，是**角色卡**不是插件）。目录被 `FileObserver` 监听，用户手工丢目录进去也能热加载。

**只有两套分支跑真正的 Android 代码**

wasd2000xl / rikkahuy 的 `PluginLoader` 接受 `apk/dex/jar/zip`，`DexClassLoader` 建隔离类加载器，
插件必须编译期依赖 `plugin-api` 模块（`RikkaPlugin`/`PluginContext` + 10 个 `extension/*`）；
hfhfhfokak 更极端，把 zip 里的 `classes*.dex` 抽出来重压成 `code.jar` 再 `DexClassLoader` 加载，
`plugin-sdk/build-plugin.sh` 用 `d8` + `android.jar` 打包。这两套是唯一「插件可以碰系统 API」的路线。

**声明式路线：插件不是程序，是配置**

ZionChat-Z 的「插件商店」装了什么都不产生——`PluginStore.kt` 里只有三个 `StorePluginSpec`
（高德 / GitHub / 12306），`StorePluginMcpSync.apply()` 把 `McpServerConfig.StreamableHTTPServer`
塞进 `settings.mcpServers`，卸载就从列表里删掉。Air-Ko 类似但落一个 JSON。
Neomix 更进一步，整个插件定义（含 JS 源码）塞进 DataStore 的一个 key，文件系统里根本没有 plugins 目录。

**签名与「安装授权不可备份」**

Mulin 安全设计最完整：`PluginMarketInstaller` 要求 staged 包的 zip 摘要与计划绑定的一致（防确认前替换），
未签名 / 未知发行者必须显式 `trustPublisher = true`，装完把工具以 `plugin_<id>_<tool>` 写进 skills 表执行。

mapleluvr 则唯一处理了备份语义：安装目录放 `noBackupFilesDir/plugin-host` 且显式排除
`filesDir/plugin-host` 旧路径，会话备份只带包哈希和原始 lease，「新安装需要重新导入包并确认权限」——
即插件本体可以备份，执行授权不行。

---

## 5. 运行时的 Node 从哪来

只有 **Mulin** 的插件运行时是 Node。它**并不"安装" Node**，而是下载整套 Ubuntu rootfs 用 proot 加载。

### 5.1 Mulin 的三级启动策略

`NodeLauncher.kt` 注释写得很明确：

1. **外置运行环境（主路径）**：proot 可用时用 rootfs 里的 `/usr/local/bin/node`。
   rootfs 来自 `app/src/main/assets/runtime/manifest-arm64-v8a.json`：
   ```
   ubuntu 24.04.5 / node 24.22.1
   archive: rootfs.tar.gz, 76,628,106 B, sha256 8fbf6365…, installed 233,573,805 B
   urls: https://museai.ltd/api/runtime/rootfs-arm64-v8a.tar.gz
         https://github.com/Zer0Qing/Muse/releases/download/runtime-r1/rootfs-arm64-v8a.tar.gz
   ```
2. **包内 Node（降级路径）**：`nativeLibraryDir/libmuse_node.so`。但 `app/src/main/.gitignore` 写着
   「P0 内置运行时产物(由 tools/runtime-pack 脚本生成；分发走独立资产渠道,不入库)」并忽略
   `app/src/main/jniLibs/`——**实际构建的 APK 里没有这个文件，这条降级路径在公开仓库里是断的**。
3. 两者都不可用 → `Missing` → `runtime_missing`。

### 5.2 为什么从「内置」改成「下载」

`runtime/build.sh` 开头给了解释：

> Node/Python 的 native 库原本打进 APK（arm64 单架构就有 98MB 是 Node 加 ICU），
> 而且 Android 10+ 不允许执行应用可写目录里的二进制。proot 自己加载 ELF，绕开这条限制，
> 所以整套环境可以放在可下载的包里，主包只留几百 KB 的 proot。

旧方案（`tools/runtime-pack/README.md`）实现得很彻底：`jniLibs/<abi>/libmuse_node.so` 是
**Node 24.18.0 LTS 的 Termux 官方构建**（NDK r29、16KB 页对齐），配套 `libc++_shared.so` /
`libssl.so` / `libcrypto.so` / `libcares.so` / `libicu{i18n,uc,data}.so` / `libsqlite3.so` / `libz.so`，
全部用 `patchelf` 改名、重写 SONAME 和 `DT_NEEDED`、设 `RPATH=$ORIGIN` 做成自包含；
npm 11.20.0 的纯 JS 部分放 assets。

> 改成 `.so` 命名是**唯一办法**：`nativeLibraryDir` 是安装时系统解压的只读区，不受 W^X 限制，可以 exec；
> assets 解压到可写目录后就不行。

### 5.3 预编译二进制：三个层次

| 形态 | 代表 | 具体文件 | 是否入库 |
|---|---|---|---|
| **A. Gradle 依赖带来的 AAR 内 .so** | 上游 + 所有插件 fork | `io.github.dokar3:quickjs-kt` 1.0.15（橘瓣/Tuzi 用 `com.whl.quickjs.wrapper`）；`libmupdf_java.so` 9.4MB | 不入库，随依赖解析 |
| **B. 直接提交进 git 的 .so** | 上游自己 | `libobscura.so`、`libsimple.so`（wangfenjin/simple v0.6.1 自编，`-DSIMPLE_WITH_JIEBA=OFF`）、`libproot_exec.so`、`libproot_loader.so` | ✅ 入库 |
| | Neomix | `libtex_poc.so` 13.6MB + `libicu{data,uc}78.so` 35MB + `assets/tex/tectonic-bundle-v3.tikzbundle`（TikZ 排版，不是 Node） | ✅ |
| | yuxinjiang218/my-rikkahub | `alpine-minirootfs-3.19.0-aarch64.tar.gz` 3.2MB + `libtermux-exec*.so` 全套 + `termux-exec.deb` | ✅ |
| | czi5w/McpHub | `libncnn.so` 4.5MB + `libsherpa-ncnn-jni.so`（语音识别） | ✅ |
| | ningbainb | `rag/…/vec0.so`（sqlite-vec） | ✅ |
| | zi-shu/FranHub | `terminal/…/libtermux.so` | ✅ |
| **C. 打进 assets 的完整运行时归档** | **123456789zws/rikkahub-apk** | `assets/offline/node/arm64/node.tar.gz` **53.5MB**、`x64/node.tar.gz` 54.1MB | ✅ 入库 |
| | yuxinjiang218 | 同上 alpine rootfs | ✅ |

**rikkahub-apk 是"内置 Node 还能跑"的样板**：它把 node 解压进 PRoot 的 rootfs（`/opt/nodejs`），
由 proot 代跑，而不是解压到私有目录后直接 exec；离线解压失败才回退联网 `npm` 安装。
`AcpEnvironmentManager.installNodeOffline()` 里还有 symlink 失败回退 wrapper 脚本、预创建 npm 缓存目录
（避免 PRoot 下 `rename ENOENT`）、写 `/etc/profile.d/rikkahub-path.sh` 等细节。

### 5.4 判断某 fork 带没带运行时

**只看 `jniLibs/` 和 `assets/` 里大于 10MB 的文件最准**：

- `.so` → exec 型（proot / termux / tex / ncnn）；
- `node.tar.gz` 或 `rootfs.tar.gz` → 整包型；
- `.tikzbundle` / `bundle` → 数据型。

> 覆盖面：846 个 fork 中扫了 235 个有自定义提交的；内置 rootfs 的全量扫描只命中
> `yuxinjiang218-creator/my-rikkahub` 一个；内置 node 的全量扫描脚本中途卡住未跑完，
> 但 235 个活跃 fork 里确实没有任何 `node.tar.gz`。
> **真正带 node 的 rikkahub-apk 和 Mulin 都不在 fork 网络里。**

---

## 6. 动态加载 .so（后续计划，暂不实施）

### 6.1 直接回答

**能运行 `.so`，但分两种"运行"，结论完全不同：**

| 方式 | 私有目录 | 结论 |
|---|---|---|
| `dlopen()` / `System.load()` 加载 .so 并调用其导出函数 | ✅ 可行 | **唯一无需 proot 的可行路径** |
| `execve()` / `ProcessBuilder` 启动 ELF 可执行文件 | ❌ 不可行 | 被 targetSdk≥29 与 SELinux 双重禁止 |

关键认知：**很多运行时以 `.so` 形式导出，而非 ELF 可执行文件**——nodejs-mobile、QuickJS、
Python-embed 走的都是这条路。

### 6.2 证据链

**(1) `execve` 被 targetSdk 卡死（官方明确）**

Android 10 行为变更文档原文：

> Execution of files from the writable app home directory is a W^X violation. Apps should load only
> the binary code that's embedded within an app's APK file. **Untrusted apps that target Android 10
> cannot invoke `execve()` directly on files within the app's home directory.**

同一页紧接着那句反而承认了 `dlopen`：

> apps that target Android 10 **cannot in-memory modify executable code from files which have been
> opened with `dlopen()`** and expect those changes to be written through to disk, because the library
> cannot have been mapped `PROT_EXEC` through a writable file descriptor.

即 `dlopen` 本身没被禁，被禁的是"可写 fd 映射 PROT_EXEC"，也就是 JIT / 自修改代码。

**(2) SELinux：`execute` 权限精确地只给了 APK**

从 LineageOS（AOSP 同源）`lineage-21.0` 策略：

`private/app.te:269`
```
allow { appdomain -isolated_app_all -mlstrustedsubject -sdk_sandbox_all }
      { app_data_file privapp_data_file }:file create_file_perms;
```
`private/app.te:273` —— 注意这里是**枚举，不是 `create_file_perms`**：
```
allow { appdomain -isolated_app_all -sdk_sandbox_all }
      { app_data_file privapp_data_file system_app_data_file }:file { getattr map read write };
```
对比 `private/app.te:437`（APK 目录）：
```
allow appdomain apk_data_file:file { getattr open read ioctl lock map x_file_perms };
```

`x_file_perms` 含 `execute`；`app_data_file` 那行只有 `{ getattr map read write }`——**没有 `execute`**。
而 `map` 是 `mmap(PROT_READ)`，`dlopen` 要的是 `execute`。

`private/app_neverallows.te:63-69` 再把这条封死：
```
neverallow { all_untrusted_apps -untrusted_app_25 -untrusted_app_27 -runas_app }
  { app_data_file privapp_data_file }:file execute_no_trans;
```

**(3) 但存在一个专门的"可执行数据"类型**

`private/app_neverallows.te:57-58`（Android 14 / API 34 与 16 都一样）：
```
# Shared libraries created by trusted components within an app home
# directory can be dlopen()ed. To maintain the W^X property, these files
# must never be writable to the app.
neverallow all_untrusted_apps app_exec_data_file:file
  { append create link relabelfrom relabelto rename setattr write };
```

这句注释就是官方对"私有目录里的 .so 能否 dlopen"的正式回答：**能，但文件必须只读**。
`app_exec_data_file` 是给这种场景预留的标签，规则只禁写、不禁 execute。Android 14 的
"动态代码加载必须只读"要求的正是这一点，两边完全自洽。

**(4) linker namespace 是第二道坎**

即使 SELinux 放行，`dlopen("/data/data/<pkg>/files/foo.so")` 默认会因 namespace 不共享而失败
（`library ... is not accessible for the namespace "classloader-namespace"`）。解决办法：`System.load()`
走 `nativeloader` 的公开 API（它会把路径加进当前 classloader namespace），或者用 `android_dlopen_ext`。

> ⚠️ 这一条是基于 `System.load()` 属公开 API 推断的，**尚未在真机实测**。落地前应先用一个最小 `.so`
> 验证一次。

### 6.3 `System.load` 与 `loadLibrary` 的区别

**两者不是同一个方法，但走同一条底层通道。**

`System.java:1728` / `:1764`：
```java
public static void load(String filename) {
    Runtime.getRuntime().load0(Reflection.getCallerClass(), filename);
}
public static void loadLibrary(String libname) {
    Runtime.getRuntime().loadLibrary0(Reflection.getCallerClass(), libname);
}
```

**`load0`（对应 `System.load`）** 只做一件事：要求绝对路径，然后直接交给 native。
```java
synchronized void load0(Class<?> fromClass, String filename) {
    if (!(new File(filename).isAbsolute())) {
        throw new UnsatisfiedLinkError("Expecting an absolute path of the library: " + filename);
    }
    String error = nativeLoad(filename, fromClass.getClassLoader(), fromClass);
```
**它完全不搜索、不拼 `lib` 前缀、不加 `.so` 后缀**，路径写什么就加载什么。

**`loadLibrary0`（对应 `System.loadLibrary`）** 走的是"按名字查找"：
```java
if (libname.indexOf((int)File.separatorChar) != -1) {
    throw new UnsatisfiedLinkError("Directory separator should not appear in library name: " + libname);
}
String filename = loader.findLibrary(libraryName);          // 交给 ClassLoader 找
if (filename == null && (loader.getClass() == PathClassLoader.class || ...)) {
    filename = System.mapLibraryName(libraryName);          // 退化成 soname 交给 linker
}
```

| | `System.load(path)` | `System.loadLibrary(name)` |
|---|---|---|
| 参数 | 绝对路径 | 纯库名，不能带 `/` |
| 是否搜 `nativeLibraryDir` | 否 | 是（`findLibrary`） |
| 能否加载私有目录 | **能** | 不能（搜不到） |
| 底层入口 | 同一个 `nativeLoad` → `OpenNativeLibrary` → `android_dlopen_ext` | 同左 |

所以：**`System.load` 是"按路径加载"，`System.loadLibrary` 是"按名字在预设目录里找"**。
两者最终都进 `libnativeloader` 的 `OpenNativeLibrary()`（`native_loader.cpp:252`），用 `android_dlopen_ext` 加载。

> 常见误解纠正：`System.load` **不是** `loadLibrary` 的别名，也不是它的重载。
> 真正的关系是"同一个 native 通道的两个 Java 入口"。

### 6.4 热更新 / 动态组件用的是哪套

**不是 `System.load`。绝大多数用的是另一条完全不同的路：`DexClassLoader`。**

| | 加载对象 | 入口 | 用于 |
|---|---|---|---|
| `System.load` / `loadLibrary` | **原生 `.so`** | `android_dlopen_ext` | JNI 库、QuickJS、proot |
| `DexClassLoader` / `PathClassLoader` | **DEX 字节码** | ART `ClassLinker` | 插件、热修复、动态模块 |

关键区别：**`DexClassLoader` 加载的是 Java/Kotlin 编译出的 DEX，在 ART 里执行，不经过 linker，
所以完全不受 `execve`/`dlopen` 那套 SELinux 限制约束**。它受的是另一套规则：Android 14 的
"动态代码加载必须只读"。

fork 里的实际写法（`wasd2000xl` 的 `PluginLoader.kt`）：
```kotlin
val classLoader = DexClassLoader(
    file.absolutePath,              // apk/dex/jar/zip
    optimizedDir.absolutePath,      // context.codeCacheDir
    null,
    javaClass.classLoader
)
val pluginClass = classLoader.loadClass(manifest.mainClass)
val plugin = pluginClass.getDeclaredConstructor().newInstance() as RikkaPlugin
```

hfhfhfokak 的补丁把两件事都做了——`.so` 走 `libDir`，DEX 走 `DexClassLoader`：
```kotlin
val jar = File(dir, "code.jar")
jar.setReadOnly()                       // Android 14+ DCL 要求
val libDir = File(dir, "lib").takeIf { it.isDirectory }?.absolutePath
val loader = DexClassLoader(jar.absolutePath, null, libDir, context.classLoader)
```
注意第二个参数传 `null`（不落 oat 缓存），第三个参数是原生库目录——`DexClassLoader` 的构造函数
本来就把"字节码"和"原生库"分成两个位置。

### 6.5 业界方案的三层

**1. Tinker / Robust（热修复）**
Tinker 核心是"DEX 差量 + 全量替换 `DexPathList`"，在 ART 上通过反射改 `BaseDexClassLoader` 的
`pathList.dexElements`；Robust 走"方法插桩 + 运行时 patch"。两者**都不碰 `.so`**
（Tinker 也支持 so 修复，但那是"重启后替换文件"，不是运行时 `dlopen`）。

**2. RePlugin / VirtualApp / Shadow（插件化）**
RePlugin 用 `DexClassLoader` + 占位 Activity 欺骗 AMS；VirtualApp 更进一步做进程/包管理虚拟化。
**插件是 APK，靠 `DexClassLoader` 加载 DEX**；`.so` 从插件 APK 里解出来放私有目录，
再用 `System.load` 或塞进 `nativeLibraryDir` 同款目录——这时才用到 `System.load`。

**3. Android App Bundle 动态功能模块**
Play Feature Delivery 的 `SplitInstallManager` 下载的是 **split APK**，由系统 `PackageManager`
安装到 `apk_data_file` 标签下——**完全不需要动态加载技巧**，因为它是"系统认可的安装"，
这也是唯一完全合规的动态组件方案。

> 以上关于 Tinker / RePlugin 的描述来自其公开实现原理，**未逐个拉源码核对版本细节**。

### 6.6 对"私有目录加载 .so"的适用范围界定

- ✅ 成立：`.so` 是**自包含原生库**，只想调它的 JNI 导出函数（QuickJS、Python embed、nodejs-mobile）。
- ❌ 不成立：想"安装一个插件 APK 并跑里面的 Activity"。那必须走 `DexClassLoader` + 占位组件，
  `System.load` 帮不上忙。
- ⚠️ 两个坑：`System.load` 加载的 `.so` **不能有 `text relocations`**，且 Android 14+ 要求文件只读
  （`app_exec_data_file` 的 neverallow 只禁写）。这两个条件必须同时满足。

所以"插件中心"的主路径是 **`DexClassLoader`（DEX 形态）**；只有插件需要原生加速
（QuickJS、ONNX、ffmpeg）时，才在 `DexClassLoader` 的 `librarySearchPath` 里放 `.so`，
或单独 `System.load`。两者是配套关系，不是替代关系。

### 6.7 本项目落地选项

本项目 `targetSdk = 37`（`app/build.gradle.kts:33`），比 Android 10 严格得多，`execve` 彻底不可行。
但 `packaging { jniLibs { useLegacyPackaging = true } }`（`app/build.gradle.kts:136`）已开着，
说明 native 库走的是"安装时解压到 `nativeLibraryDir`"的老路径——**这是现有 `libproot_exec.so`
能 exec 的原因，因为 `nativeLibraryDir` 是只读的 `apk_data_file`，不受 `app_data_file` 限制**。

两条可选：

- **保持现有架构**：继续用 `nativeLibraryDir` 放可执行文件（必须随 APK 打包，无法下载）。
  Mulin 早期就是这个做法，因为 98MB 太大才改 proot。
- **支持下载运行时**：只能走 `System.load()` + 私有目录，且必须是 `.so` 形态、只读、自包含。
  这需要把目标运行时编译成库（`--enable-shared` / `-DBUILD_SHARED_LIBS=ON`），而不是可执行文件。

**务实折中**：把体积小的解释器（QuickJS 约 1MB）用 `System.load()` 从私有目录加载以支持热更新，
把体积大的工具链留在 APK 的 `nativeLibraryDir`。这样既避开 proot，又不牺牲"可下载"。

---

## 7. 待办与未完成核实

- [ ] **真机验证 `System.load` 加载私有目录 `.so`**：写一个最小 `.so`（只导出 `JNI_OnLoad` +
      一个返回字符串的函数），放进 `filesDir`，`setReadOnly()` 后 `System.load()`，确认 linker
      namespace 是否放行。这是 6.2(4) 唯一的推断项。
- [ ] 验证 Android 16（API 36）上 `app_exec_data_file` 行为是否变化（已核对 `lineage-23.0` 策略
      文本一致，但未在真机验证）。
- [ ] 若确定做插件中心，先定载体（QuickJS / 声明式 / DEX），再定市场是否需要审核队列。
- [ ] 内置 node 的全量 fork 扫描脚本未跑完，如需完整结论应重跑（脚本思路见 2 节）。

---

## 8. 参考来源

| 内容 | 来源 |
|---|---|
| `execve` 限制、`dlopen` 允许 | https://developer.android.com/about/versions/10/behavior-changes-10#execute-permission |
| 动态代码加载必须只读 | https://developer.android.com/about/versions/14/behavior-changes-14#dynamic-code-loading |
| `extractNativeLibs` 语义 | https://developer.android.com/guide/topics/manifest/application-element#extractNativeLibs |
| SELinux `app.te` / `app_neverallows.te` | `LineageOS/android_system_sepolicy` 的 `lineage-21.0`（Android 14）与 `lineage-23.0`（Android 16）分支 |
| `System.java` / `Runtime.java` | `LineageOS/android_libcore` `lineage-21.0` 的 `ojluni/src/main/java/java/lang/` |
| `OpenNativeLibrary` | `LineageOS/android_art` `lineage-21.0` 的 `libnativeloader/native_loader.cpp:252` |
| nodejs-mobile（`.so` 形态 Node） | https://github.com/nodejs-mobile/nodejs-mobile-react-native |
| Mulin 运行时清单 | `Zer0Qing/Mulin` 的 `app/src/main/assets/runtime/manifest-arm64-v8a.json`、`runtime/build.sh`、`tools/runtime-pack/README.md` |
| rikkahub-apk 离线 Node | `123456789zws/rikkahub-apk` 的 `app/src/main/java/me/rerere/rikkahub/data/ai/agent/AcpEnvironmentManager.kt`、`assets/offline/node/{arm64,x64}/node.tar.gz` |
