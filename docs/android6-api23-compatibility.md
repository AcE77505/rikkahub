# Android 6（API 23）兼容性调查

> 结论先行：**不支持，也不建议支持**。上游及所有可用 fork 的 `minSdk` 都不低于 24；本仓库维持 `minSdk = 24`（Android 7.0）。降到 23 的硬阻塞来自依赖生态，而不是本项目代码。

## 1. 背景

- 目标：确认是否存在兼容 Android 6.0（API 23）的 RikkaHub 分支，或把本仓库降到 23 的可行性。
- 上游：`rikkahub/rikkahub`，AGPL-3.0，975 个 fork（API 实际可见 844 个）。
- 本仓库：`AcE77505/rikkahub`，在 `minSdk 26 → 24` 的改造之后，已经是最低的 Android 构建分支。

## 2. Fork 调查结果

逐页拉取 fork 列表，读取 `app/build.gradle.kts` / `gradle/libs.versions.toml` 的 `minSdk`；读不到的再用 `build.gradle`、根 `build.gradle.kts`、`build-logic`、仓库 API 核实。

| minSdk | 数量 | 说明 |
|---|---|---|
| 26（Android 8.0） | 813 | 所有正常 fork 的默认值，即上游现状 |
| 24（Android 7.0） | 1 | `AcE77505/rikkahub`，本仓库 |
| 28（Android 9） | 1 | `atNyaChan/NyanChat`，改高了 |
| 无 Android 构建 | 29 | 18 个仓库已 404（删除或转私有）、7 个桌面版/非 Android、1 个空仓库、1 个「只放构建配方」的 32 位 ARM 构建仓 |

补充说明：

- `Mr-Drinking/rikkahub-armeabi-v7a` 面向 32 位 ARM（不少 Android 6 设备是 armeabi-v7a），但它不动 `minSdk`，只改 ABI（`abiFilters`）、签名和 Firebase 占位配置；`master` 分支逐字节镜像上游，仍是 26。README 明确写「不修改任何功能代码，只动构建配置」。
- 结论：**不存在支持 API 23 的 fork**。

## 3. 本仓库降到 23 的实际阻塞

把 `app`、`build-logic` convention、`search`、`web`、`app/baselineprofile` 的 `minSdk` 改为 23 后，Kotlin 编译可以通过（编译期不校验 minSdk），失败发生在 manifest 合并：

```
uses-sdk:minSdkVersion 23 cannot be smaller than version 24 declared in library
[...] as the library might be using APIs not available in 23
```

这是 AGP 的保护性检查：依赖 AAR 自己声明了 `minSdk 24`，合并时会拒绝更低的 `minSdk`。逐个加 `tools:overrideLibrary` 可以绕过，但运行时是否崩溃要逐库验证，且每次依赖升级都要重新核对。

### 3.1 运行时 classpath 上的阻塞依赖

把依赖缓存的 AAR 清单与 `:app:githubDebugRuntimeClasspath` 的实际坐标交叉比对，**21 个运行时依赖硬性声明 `minSdk 24`**：

| 依赖 | 当前版本 | 可降到 ≤23 的最低版本 |
|---|---|---|
| `androidx.compose.material3:material3` | 1.5.0-rc01 | 1.4.0 降到 21，但会失去 M3 Expressive |
| `androidx.compose.material3:material3-ripple` | 1.5.0-rc01 | 随 material3 一起降 |
| `androidx.datastore:datastore`（含 core / preferences / preferences-core） | 1.3.0 | 1.2.0 → 23；1.1.7 → 19 |
| `androidx.ink:ink-{authoring,authoring-compose,brush,geometry,nativeloader,rendering,strokes}` | 1.1.0-alpha10 | 1.1.0-alpha01 → 23；1.0.0-alpha01 → 21（回退 9~12 个 alpha 版本） |
| `androidx.navigation3:navigation3-runtime` / `-ui` | 1.2.1 | 1.1.0 / 1.0.0 → 23 |
| `androidx.work:work-runtime` / `-ktx` | 2.12.0 | 2.11.0 → 23；2.10.5 → 21 |
| `com.github.rikkahub:hugeicons-compose` | 1.5 | **无**：1.0 / 1.3 / 1.4 / 1.5 全部为 24 |
| `com.jvziyaoyao.scale:image-viewer` | 1.1.0-alpha.7 | **无**：alpha.2 / alpha.7 / 1.1.1-beta.3 全部为 24 |
| `com.jvziyaoyao.scale:zoomable-view` | 1.1.0-alpha.7 | **无**：同上 |
| `com.termux.termux-app:terminal-view` | 0.118.0 | **无**：仓库只保留 1.0+，均为 24 |

`baselineprofile` 模块使用的 `androidx.benchmark:*` 也是 24，但只影响基准测试 APK，不进入主 APK。

**Firebase / GMS 不参与**：`gradle/libs.versions.toml` 里仍留有 `firebase-bom`、`firebase-analytics`、`firebase-crashlytics`、`google-services` 的版本条目，但没有任何 `build.gradle.kts` 引用它们（既不 apply 插件，也不声明依赖）。实测 `:app:githubDebugRuntimeClasspath` 与 `:app:playDebugRuntimeClasspath` 中 firebase / play-services / datatransport 的命中数均为 0——这些只是 Gradle `modules-2` 缓存里的历史下载残留。`distribution` 的两个渠道目前都不含崩溃统计与统计分析 SDK，判断渠道差异只看 `BuildConfig.IS_PLAY_STORE`。

### 3.2 没有可用低版本的库

三类必须 `tools:overrideLibrary` 强行绕过、无法靠降版本解决的依赖：

1. `hugeicons-compose`：所有已发布版本都是 24（图标库，全 App 使用）。
2. `image-viewer` / `zoomable-view`：所有已发布版本都是 24（图片预览、缩放）。
3. `terminal-view`（以及 `terminal-emulator`）：1.0 以上全部 24（终端 UI）。

`material3` 虽然可退到 1.4.0（21），但 1.5 是 M3 Expressive 的来源；按 AGENTS.md 的设计要求，新界面应使用 Expressive 组件与动效，回退等于放弃设计语言。

## 4. 可选方案与代价

| 方案 | 代价 |
|---|---|
| **维持 minSdk 24（当前选择）** | 不支持 Android 6；无额外维护成本 |
| 全量降依赖 + `overrideLibrary` | material3 退回 1.4（丢 Expressive）、ink 回退近一年 alpha、nav3/work/datastore 降版；hugeicons / image-viewer / terminal-view 只能强制绕过，需在 API 23 真机逐项验证 |
| 只 `overrideLibrary`，不降依赖 | 表面可编译，但 21 个库声明的 24 下限意味着它们在 23 上未经验证；风险集中在启动路径（图标、数据库、终端） |

## 5. 若将来确需 API 23 的建议顺序

1. 先确认具体设备/ROM 的 ABI（armeabi-v7a 还是 armeabi），这决定是否需要额外的 32 位原生库（`libsimple.so`、proot 相关 `.so`），工作量可能大于 `minSdk` 本身。
2. 按 §3.2 先解决三个「无低版本」的库：评估替代实现（自绘图标、Coil + 自定义缩放、终端 UI 自研），而不是靠 `overrideLibrary`。
3. 依赖降到 23 后再处理代码层：本项目已有 `SymlinkCompat`、`AudioFocusController`、`exitValue()` 轮询等 API 26 兼容层；23 相对 24 主要新增的差异点是 `javax.crypto`/`KeyStore` 行为、`Notification` 渠道（API 26 已处理）、以及部分 `java.util.function` 需脱糖，需重新跑一遍 `lint` 的 `NewApi`。
4. 最后在 API 23 真机做冷启动、数据库打开（`libsimple.so` FTS5）、图片预览、终端四个路径的验证。

## 6. 参考

- 上游：<https://github.com/rikkahub/rikkahub>
- 32 位 ARM 构建（非 Android 6 适配）：<https://github.com/Mr-Drinking/rikkahub-armeabi-v7a>
- 本仓库此前的 API 24 改造记录：`docs/upstream-sync-history.md` §5.1、`UPSTREAM_CHANGES.md` §4.5
