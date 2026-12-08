package me.rerere.workspace.ssh

/** Windows 盘符路径：`C:\x`、`C:/x`；UNC 路径 `\\server\share` */
private val WINDOWS_DRIVE_PATH = Regex("""^[A-Za-z]:[/\\]""")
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
 * 规范化 Windows 路径：`C:\Users\me` → `C:/Users/me`。
 *
 * 刻意不留前导斜杠。JDK 的 `Paths.get("/C:/Users/me")` 会抛
 * `InvalidPathException`（JDK 报 "Invalid filename"），而 `C:/Users/me`
 * 在 JDK、OpenSSH for Windows 的 sftp、Git Bash 三处都能正常解析。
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
    return if (isUnc) "//$body" else body
}

/** 把规范化路径转成远程 shell 可用的形式；Windows 与 POSIX 都直接用规范化结果 */
internal fun toShellPath(path: String): String =
    if (isWindowsRemotePath(path)) normalizeWindowsAbsolute(path) else path

/** 按远端路径形态选规范化方式：Windows 盘符路径走 [normalizeWindowsAbsolute]，其余走 POSIX 规则 */
internal fun normalizeRemoteAbsolute(path: String): String =
    if (isWindowsRemotePath(path)) normalizeWindowsAbsolute(path) else normalizeAbsolute(path)
