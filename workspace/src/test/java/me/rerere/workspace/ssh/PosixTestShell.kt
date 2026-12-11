package me.rerere.workspace.ssh

import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.shell.InvertedShell
import org.apache.sshd.server.shell.InvertedShellWrapper
import org.apache.sshd.server.shell.ProcessShellFactory
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * 测试用 sshd 服务器执行 exec 请求的 POSIX shell。
 *
 * 生产端假定远端是 POSIX（Windows 远端走 cmd.exe 分支），测试要模拟同样的环境。
 * MINA SSHD 自带的 factory 在 Windows 上会用 `cmd.exe /C`，跑不了测试里的 POSIX 命令，
 * 所以 Windows 上改用 Git for Windows 的 `sh.exe`（GitHub 的 `windows-latest` 自带），
 * 并把路径写成它认识的 `/c/Users/...` 形式。
 *
 * 做法参考 `yahyafati/PoolPrint` 的 `PosixShell.kt`；没有 `sh` 时由调用方跳过测试。
 */
internal object PosixTestShell {
    /** 宿主是否为 Windows：部分用例依赖 POSIX 文件系统或 shell 语义，Windows 上跳过 */
    val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows")

    /** 本机可用的 POSIX `sh`；Windows 上没装 Git for Windows 时为 null */
    val executable: String? by lazy {
        if (!isWindows) return@lazy "/bin/sh"
        val programDirs = listOfNotNull(
            System.getenv("ProgramFiles"),
            System.getenv("ProgramW6432"),
            "C:\\Program Files",
        )
        val candidates = programDirs.flatMap { dir ->
            listOf(File(dir, "Git\\bin\\sh.exe"), File(dir, "Git\\usr\\bin\\sh.exe"))
        } + System.getenv("PATH").orEmpty()
            .split(File.pathSeparatorChar)
            .filter { it.isNotBlank() }
            .map { File(it, "sh.exe") }
        candidates.firstOrNull { it.isFile }?.absolutePath
    }

    /** 路径在 shell 眼里的样子：Unix 原样返回，Windows 的 `C:\a\b` 转成 `/c/a/b` */
    fun path(file: File): String {
        val text = file.absolutePath
        if (!isWindows) return text
        val match = Regex("""^([A-Za-z]):[/\\](.*)$""").find(text) ?: return text.replace('\\', '/')
        return "/" + match.groupValues[1].lowercase() + "/" + match.groupValues[2].replace('\\', '/')
    }

    /**
     * shell 输出里的路径还原成本地路径，供断言与 [File] 比较。
     *
     * Windows 上 `pwd` 给出 `/c/Users/...`，本地是 `C:\Users\...`；Unix 原样返回。
     */
    fun toLocalPath(text: String): String {
        if (!isWindows) return text
        val match = Regex("""^/([A-Za-z])/(.*)$""").find(text) ?: return text
        return match.groupValues[1].uppercase() + ":/" + match.groupValues[2]
    }

    /**
     * 把每个 exec 请求跑成 `<sh> -c <命令>`，与真实 POSIX 远端一致。
     *
     * 测试服务器的 SFTP 用虚拟根（[virtualRoot]），而 shell 跑在真实文件系统上，
     * 所以命令里的虚拟路径要先换成真实路径的 shell 形式（[realRoot]），
     * 否则 `cd /remote` 会找不到目录。
     */
    internal class Factory(
        command: String,
        private val virtualRoot: String? = null,
        private val realRoot: String? = null,
        private val homeDir: File? = null,
    ) : ProcessShellFactory(command, command) {
        override fun resolveEffectiveCommand(
            channel: ChannelSession,
            rawCommand: String,
            parsedElements: List<String>?,
        ): List<String> {
            // 生产端用 `cmd /c ver` 探测 Windows 远端。这台测试服务器代表 POSIX 远端,
            // 但宿主可能就是 Windows, sh.exe 下 cmd.exe 真的能跑, 会让探测误判成 Windows;
            // 所以按真实 POSIX 机器上「没有 cmd」的行为回失败。
            if (rawCommand.trim() == "cmd /c ver") {
                return listOf(checkNotNull(executable) { "No POSIX sh" }, "-c", "echo 'cmd: not found' >&2; exit 127")
            }
            var cmd = rawCommand
            if (virtualRoot != null && realRoot != null && virtualRoot != realRoot) {
                cmd = cmd.replace(virtualRoot, realRoot)
            }
            val prefixed = homeDir
                ?.let { "HOME='${path(it)}'; export HOME; SHELL='/bin/sh'; export SHELL; $cmd" }
                ?: cmd
            return listOf(checkNotNull(executable) { "No POSIX sh" }, "-c", prefixed)
        }

        override fun createShell(channel: ChannelSession): Command =
            OpenSshLikeShellWrapper(createInvertedShell(channel))
    }

    /**
     * MINA 的 wrapper 在向已停止读取 stdin 的进程写入失败时（broken pipe）会放弃整个 shell，
     * 并丢掉进程最后一段 stdout/stderr；OpenSSH 则是停止喂 stdin、仍然送出输出和退出码。
     * 这里照 OpenSSH 的行为做，否则「命令很快退出」的用例会读到空输出。
     * 与 `yahyafati/PoolPrint` 的 `OpenSshLikeShellWrapper` 一致。
     */
    private class OpenSshLikeShellWrapper(shell: InvertedShell) : InvertedShellWrapper(shell) {
        @Volatile
        private var stdinBroken = false
        private var channelIn: InputStream? = null

        override fun setInputStream(input: InputStream) {
            channelIn = input
            super.setInputStream(input)
        }

        override fun pumpStream(input: InputStream, out: OutputStream, buffer: ByteArray): Boolean {
            if (input !== channelIn) return super.pumpStream(input, out, buffer)
            if (stdinBroken) return false
            return try {
                super.pumpStream(input, out, buffer)
            } catch (e: IOException) {
                stdinBroken = true
                runCatching { out.close() }
                false
            }
        }
    }
}
