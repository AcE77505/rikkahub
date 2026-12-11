package me.rerere.workspace.ssh

/**
 * Windows 盘符路径：`C:\x`、`C:/x`，以及 OpenSSH for Windows 的 SFTP 形式 `/C:/x`。
 *
 * 前导斜杠那种形式必须一起认：`remoteDir` 存下来的往往是 `/C:/Users/me`（SFTP 侧能直接 stat 它），
 * 只匹配 `^[A-Za-z]:` 会漏掉——SFTP 照常工作（`/C:/x` 是合法绝对路径），命令却因此
 * 被判成 POSIX 远端、包成 `'env' ... 'cmd.exe' -l -c ...` 发过去，cmd 只会回「'env' 不是内部或外部命令」。
 */
private val WINDOWS_DRIVE_PATH = Regex("""^/?[A-Za-z]:[/\\]""")
private val WINDOWS_UNC_PATH = Regex("""^(\\\\|//)[^/\\]""")

/**
 * 远端路径是否属于 Windows 体系（OpenSSH for Windows）。
 *
 * 用路径形态判断而不是探测远端：`layout` 在建立连接之前就要算出来，
 * 走探测会陷入先有鸡还是先有蛋。形态判断对 SFTP 与命令拼接都能保持一致。
 */
fun isWindowsRemotePath(path: String): Boolean {
    val p = path.trim()
    if (p.isEmpty()) return false
    return WINDOWS_DRIVE_PATH.containsMatchIn(p) || WINDOWS_UNC_PATH.containsMatchIn(p)
}

/**
 * 规范化 Windows 路径为 **SFTP 绝对形式**：`C:\Users\me` → `/C:/Users/me`。
 *
 * SFTP 侧必须带前导斜杠，否则路径按相对当前目录解析——这正是「写 C 盘正常、写 D 盘却落到
 * `C:/Users/me/D:/...`」的原因：`mkdir` 用的是带斜杠的 `/D:/test`（在 D 盘建了目录），
 * `put` 用不带斜杠的 `D:/test/a.txt`（当成相对路径）。所以这里统一补上前导斜杠。
 *
 * 给 cmd 用的盘符形式（`C:/Users/me`，`cd /d` 不接受前导斜杠）由 [toShellPath] 剥掉。
 * UNC 路径保留 `//server/share` 形式。
 */
internal fun normalizeWindowsAbsolute(path: String): String {
    val unified = path.trim().replace('\\', '/')
    val isUnc = unified.startsWith("//")
    val segments = ArrayDeque<String>()
    unified.trimStart('/').split('/').forEach { segment ->
        when (segment) {
            "", "." -> Unit
            ".." -> segments.removeLastOrNull()
            else -> segments.addLast(segment)
        }
    }
    require(segments.isNotEmpty()) { "Path must be absolute: $path" }
    val body = segments.joinToString("/")
    return if (isUnc) "//$body" else "/$body"
}

/**
 * 把规范化路径转成远程 shell（cmd）可用的形式。
 *
 * cmd 的 `cd /d` 要盘符形式 `C:/Users/me`，不接受 `/C:/...`（实测不报错但不切换，
 * 命令会静默跑在默认目录），所以 Windows 路径统一剥掉前导斜杠；UNC 保留 `//server/share`。
 */
internal fun toShellPath(path: String): String {
    if (!isWindowsRemotePath(path)) return path
    val normalized = normalizeWindowsAbsolute(path)
    return if (normalized.startsWith("//")) normalized else normalized.removePrefix("/")
}

/** 按远端路径形态选规范化方式：Windows 盘符路径走 [normalizeWindowsAbsolute]，其余走 POSIX 规则 */
internal fun normalizeRemoteAbsolute(path: String): String =
    if (isWindowsRemotePath(path)) normalizeWindowsAbsolute(path) else normalizeAbsolute(path)

/**
 * 远端 OS 探测结论：`cmd /c ver` 输出里带 Windows 字样即判为 Windows，否则看 `uname -s`。
 *
 * 两条命令都要问，不能只按先问到的结果下结论：Windows 上装了 Git for Windows 时
 * `uname -s` 会成功输出 `MINGW64_NT-10.0`（不含 "Windows" 字样），先问 uname 就会把
 * Windows 远端误判成 POSIX；反过来 Linux 上 `cmd` 根本不存在。所以 Windows 优先。
 *
 * 注意：探测本身并不可靠（`cmd /c ver` 在某些 sshd / 环境里会失败且输出为空），
 * 判定远端是不是 Windows 应该以 [isWindowsRemote] 为准，本函数只提供探测侧的输入。
 *
 * @param unameOutput `uname -s` 的 (stdout, stderr)；命令没成功执行时为 null
 * @param verOutput `cmd /c ver` 的 stdout；命令没成功执行时为 null
 */
internal fun classifyRemoteOs(
    unameOutput: Pair<String, String>? = null,
    verOutput: String? = null,
): SshRemoteOs {
    if (verOutput.orEmpty().contains("Windows", ignoreCase = true)) return SshRemoteOs.WINDOWS
    if (unameOutput != null) {
        val (stdout, stderr) = unameOutput
        if (stdout.contains("Windows", ignoreCase = true)) return SshRemoteOs.WINDOWS
        if (stdout.isNotBlank() && stderr.isBlank()) return SshRemoteOs.POSIX
    }
    return SshRemoteOs.POSIX
}

/**
 * 远端是否为 Windows：**以配置里的 `remoteDir` 路径形态为准**，探测结果只在路径看不出来时兜底。
 *
 * Windows 工作区的 `remoteDir` 是盘符或 UNC 路径（`C:/Users/me` 或 `/C:/Users/me`），
 * 这条判据不依赖任何远端命令，与 SFTP 侧 `layoutOf` / `resolve` 完全一致，
 * 不会出现「文件能读写、命令却按 POSIX 发」的错位。
 *
 * 实测教训：`cmd /c ver` 与 `uname -s` 在目标环境里都返回 exit=1、输出为空，
 * 只看探测结果就会把 Windows 远端判成 POSIX。
 */
internal fun isWindowsRemote(remoteDir: String, detectedOs: SshRemoteOs): Boolean =
    isWindowsRemotePath(remoteDir) || detectedOs == SshRemoteOs.WINDOWS

/**
 * 拼出 Windows 远端要执行的 exec 命令行。
 *
 * sshd 把 exec 请求原样交给 `cmd.exe /c <命令>`，这里自己再包一层 [cmd.exe] 是为了：
 * - `/d` 关掉 AutoRun，避免注册表里的启动脚本污染输出；
 * - `/s` + 最外层一对引号，让 cmd 只剥掉最外层引号、内部引号原样保留，
 *   工作目录和用户命令里的引号因此不会被 cmd 二次拆解；
 * - 不用批处理的 `%~1`：`cmd /c` 的命令行里 `%~1` 不会展开（只有批处理文件里才会），
 *   `cd /d "%~1"` 会原样把字面量 `%~1` 交给 cd，导致目录切换失败、命令跑在默认目录；
 * - 不用 `(命令)` 包住用户命令：命令里出现 `)` 时 cmd 会报「此时不应有 )」。
 *
 * `cd /d` 允许跨盘符切换，`2>nul` 吞掉目录不存在时的报错；用 `&` 而不是 `&&`，
 * 让工作目录缺失时命令仍按默认目录执行，和 POSIX 分支失败即中止的差异由调用方承担。
 */
internal fun windowsCommandLine(workingDir: String, command: String): String {
    require(!workingDir.contains('"')) { "Working directory contains a quote: $workingDir" }
    return "cmd.exe /d /s /c \"cd /d \"\"$workingDir\"\" 2>nul & $command\""
}
