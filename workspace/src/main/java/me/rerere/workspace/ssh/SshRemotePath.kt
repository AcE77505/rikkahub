package me.rerere.workspace.ssh

/** Windows 盘符路径：`C:\x`、`C:/x`、`/C:/x`；UNC 路径 `\\server\share` */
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
 * 规范化 Windows 盘符路径，得到 SFTP 使用的形式：`C:\Users\me` → `/C:/Users/me`。
 *
 * OpenSSH for Windows 的 SFTP 把盘符放在根下（`/C:/...`），而 cmd.exe 用 `C:/...`，
 * 两种形式在 [toShellPath] 里互相转换。
 */
internal fun normalizeWindowsAbsolute(path: String): String {
    val unified = path.trim().replace('\\', '/').trimStart('/')
    val segments = ArrayDeque<String>()
    unified.split('/').forEach { segment ->
        when (segment) {
            "", "." -> Unit
            ".." -> segments.removeLastOrNull()
            else -> segments.addLast(segment)
        }
    }
    require(segments.isNotEmpty()) { "Path must be absolute: $path" }
    return "/" + segments.joinToString("/")
}

/** 把 SFTP 形式转成远程 shell 可用的形式：`/C:/Users/me` → `C:/Users/me`；POSIX 原样返回 */
internal fun toShellPath(path: String): String =
    if (isWindowsRemotePath(path)) path.trim().replace('\\', '/').trimStart('/') else path

/** 按远端路径形态选规范化方式：Windows 盘符路径走 [normalizeWindowsAbsolute]，其余走 POSIX 规则 */
internal fun normalizeRemoteAbsolute(path: String): String =
    if (isWindowsRemotePath(path)) normalizeWindowsAbsolute(path) else normalizeAbsolute(path)
