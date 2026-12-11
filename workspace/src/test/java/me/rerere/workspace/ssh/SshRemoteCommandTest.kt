package me.rerere.workspace.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 远端 OS 判定与 Windows 命令行拼装。
 *
 * 这两处出错的表现都是「命令发出去但什么都不对」：判错 OS 会把 POSIX 包装脚本发给 cmd，
 * 拼错命令行会让 `cd` 静默失败、命令跑在默认目录，所以逻辑抽成纯函数单独测。
 */
class SshRemoteCommandTest {
    @Test
    fun cmdVerWithWindowsWinsOverGitBashUname() {
        // Windows + Git for Windows：`uname -s` 成功输出 MINGW64_NT-10.0，不含 "Windows"
        assertEquals(
            SshRemoteOs.WINDOWS,
            classifyRemoteOs(
                unameOutput = "MINGW64_NT-10.0-22000" to "",
                verOutput = "\r\nMicrosoft Windows [版本 10.0.22000.856]\r\n",
            ),
        )
    }

    @Test
    fun unameAloneMeansPosix() {
        assertEquals(
            SshRemoteOs.POSIX,
            classifyRemoteOs(unameOutput = "Linux" to "", verOutput = null),
        )
        assertEquals(
            SshRemoteOs.POSIX,
            classifyRemoteOs(unameOutput = "Darwin" to "", verOutput = ""),
        )
    }

    @Test
    fun unameReportingWindowsIsWindows() {
        assertEquals(
            SshRemoteOs.WINDOWS,
            classifyRemoteOs(unameOutput = "Windows_NT" to "", verOutput = null),
        )
    }

    @Test
    fun failedProbesFallBackToPosix() {
        assertEquals(SshRemoteOs.POSIX, classifyRemoteOs(unameOutput = null, verOutput = null))
        // uname 失败时会带 stderr（如 cmd 的「不是内部或外部命令」）
        assertEquals(
            SshRemoteOs.POSIX,
            classifyRemoteOs(unameOutput = "" to "'uname' 不是内部或外部命令", verOutput = null),
        )
    }

    @Test
    fun windowsPathAlwaysNormalizesToSftpAbsoluteFormForAnyDrive() {
        // JSch 的 put 不会自动补前导斜杠：不带斜杠的 "D:/x" 会被当相对路径
        // 解析成 /C:/Users/me/D:/x，写入因此失败（SSH_FX_NO_SUCH_FILE）。
        // 所以无论哪个盘，normalizeRemoteAbsolute 都必须产出 /X:/... 形式。
        for (drive in listOf("C", "D", "E")) {
            assertEquals("/$drive:/dir/a.txt", normalizeRemoteAbsolute("$drive:/dir/a.txt"))
            assertEquals("/$drive:/dir/a.txt", normalizeRemoteAbsolute("""$drive:\dir\a.txt"""))
            assertEquals("/$drive:/dir/a.txt", normalizeRemoteAbsolute("/$drive:/dir/a.txt"))
        }
        // 交给 cmd 时再剥掉斜杠
        assertEquals("D:/dir", toShellPath("/D:/dir"))
    }

    @Test
    fun windowsRemoteDirWinsEvenWhenProbeSaysPosix() {
        // 复现真机 bug：装了 Git for Windows 的 Windows 远端被探测成 POSIX，
        // 但 remoteDir 是盘符路径，必须仍然走 cmd.exe 分支
        assertEquals(SshRemoteOs.POSIX, classifyRemoteOs(unameOutput = "MINGW64_NT-10.0-22000" to "", verOutput = null))
        assertTrue(isWindowsRemote("C:/Users/77505", SshRemoteOs.POSIX))
        assertTrue(isWindowsRemote("C:/Users/77505/rikkahub", SshRemoteOs.POSIX))
        assertTrue(isWindowsRemote("//server/share", SshRemoteOs.POSIX))
    }

    @Test
    fun probeResultStillUsedWhenRemoteDirLooksPosix() {
        // remoteDir 是 /home/me（如 ~ 解析后）时仍应听探测结果
        assertFalse(isWindowsRemote("/home/me", SshRemoteOs.POSIX))
        assertTrue(isWindowsRemote("/home/me", SshRemoteOs.WINDOWS))
    }

    @Test
    fun sftpStyleWindowsPathIsAlsoDetected() {
        // OpenSSH for Windows 的 SFTP 形式：/C:/Users/me
        assertTrue(isWindowsRemotePath("/C:/Users/77505"))
        assertTrue(isWindowsRemote("/C:/Users/77505", SshRemoteOs.POSIX))
        assertTrue(isWindowsRemotePath("C:/Users/77505"))
        assertTrue(isWindowsRemotePath("""C:\Users\77505"""))
        assertTrue(isWindowsRemotePath("//server/share"))
        // POSIX 路径不能被误判
        assertFalse(isWindowsRemotePath("/home/me"))
        assertFalse(isWindowsRemotePath("/data/a:b"))
    }

    @Test
    fun sftpPathAlwaysGetsLeadingSlashWhileShellPathDropsIt() {
        // SFTP 侧必须是绝对路径：不带前导斜杠会被当成相对路径，
        // 于是写 D 盘会落到「当前目录 + D:/...」而不是 D 盘根
        assertEquals("/C:/Users/77505", normalizeWindowsAbsolute("/C:/Users/77505"))
        assertEquals("/C:/Users/77505", normalizeWindowsAbsolute("C:/Users/77505"))
        assertEquals("/D:/data/a.txt", normalizeWindowsAbsolute("""D:\data\a.txt"""))
        // cmd 的 cd /d 只接受盘符形式
        assertEquals("C:/Users/77505", toShellPath("/C:/Users/77505"))
        assertEquals("C:/Users/77505", toShellPath("""C:\Users\77505"""))
        assertEquals("D:/data", toShellPath("D:/data"))
        // UNC 两种形式都保留双斜杠
        assertEquals("//server/share", normalizeWindowsAbsolute("//server/share"))
        assertEquals("//server/share", toShellPath("//server/share"))
    }

    @Test
    fun windowsCommandLineQuotesWorkingDirectoryAndKeepsCommand() {
        assertEquals(
            "cmd.exe /d /s /c \"cd /d \"\"C:/Users/me\"\" 2>nul & echo hello\"",
            windowsCommandLine("C:/Users/me", "echo hello"),
        )
    }

    @Test
    fun windowsCommandLineDoesNotUseBatchPositionalParameter() {
        val line = windowsCommandLine("C:/Users/me", "echo hello")
        // `%~1` 只在批处理文件里展开，`cmd /c` 的命令行里是字面量，会让 cd 拿到非法路径
        assertFalse(line.contains("%~1"))
        // 不用括号包住用户命令：命令里出现 `)` 时 cmd 会报「此时不应有 )」
        assertFalse(line.contains("& ("))
    }

    @Test
    fun windowsCommandLineKeepsWorkingDirectoryWithSpaces() {
        val line = windowsCommandLine("C:/Program Files/app", "cd")
        assertTrue(line.contains("\"\"C:/Program Files/app\"\""))
    }
}
