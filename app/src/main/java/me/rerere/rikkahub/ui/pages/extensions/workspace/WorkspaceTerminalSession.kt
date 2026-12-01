package me.rerere.rikkahub.ui.pages.extensions.workspace

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.core.net.toUri
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.SshRunner
import me.rerere.workspace.SshTarget
import org.koin.core.context.GlobalContext
import kotlinx.coroutines.runBlocking
import java.io.File

internal fun createWorkspaceTerminalSession(
    context: Context,
    root: String,
    client: TerminalSessionClient,
): TerminalSession {
    val appContext = context.applicationContext
    val workspaceDir = File(File(appContext.filesDir, "workspaces"), root)
    val repository: WorkspaceRepository = GlobalContext.get().get()
    // 这里只有目录名（root），主键要另外查；直接用 root 当 id 会查不到
    val workspace = runBlocking { repository.getByRoot(root) }
    // SSH 工作区：终端直接跑 ssh -tt，PTY 接到远端 shell
    workspace?.sshTarget()?.let { target ->
        return createSshTerminalSession(appContext, workspace, target, client)
    }
    if (workspace?.isLinux == true) {
        val launch = runBlocking { repository.terminalLaunch(workspace.id) }
            ?: error("PRoot terminal is unavailable")
        return TerminalSession(
            launch.executable,
            launch.cwd,
            launch.args.toTypedArray(),
            launch.env.toTypedArray(),
            2_000,
            client,
        ).apply {
            mSessionName = workspace.name
        }
    }
    // 工作区目录可能是用户指定的绝对路径，取不到时回落到默认 files 目录；
    // HOME / TMPDIR 也跟随这个目录，避免终端和工作区工具写回默认沙箱
    val customDir = workspace?.let { it.directory?.takeIf { dir -> dir.startsWith("/") } }
        ?.let { File(it) }
    val workingDir = customDir ?: File(workspaceDir, "files")
    workingDir.mkdirs()
    val baseDir = customDir ?: workspaceDir
    val homeDir = File(baseDir, "home").apply { mkdirs() }
    val tempDir = File(baseDir, "tmp").apply { mkdirs() }
    val toolchain = workspace?.let { ws ->
        runBlocking { runCatching { repository.toolchainEnvironment(ws.id) }.getOrNull() }
    }

    val shell = toolchain?.shellPath ?: DEFAULT_SHELL
    val systemPath = "/system/bin:/system/xbin:/vendor/bin:/sbin:/bin"
    // 内置命令（obscura）排在工具链前面，保证终端里直接敲命令就能用
    val path = (repository.bundledBinPath() + toolchain?.pathPrepend.orEmpty() + listOf(systemPath, "/usr/bin", "/usr/local/bin"))
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(":")

    val env = buildList {
        add("PATH=$path")
        add("HOME=${homeDir.absolutePath}")
        add("TMPDIR=${tempDir.absolutePath}")
        add("SHELL=$shell")
        add("TERM=xterm-256color")
        add("LANG=C.UTF-8")
        add("LC_ALL=C.UTF-8")
        toolchain?.extraEnv?.forEach { (key, value) -> add("$key=$value") }
    }

    return TerminalSession(
        shell,
        workingDir.absolutePath,
        emptyArray(),
        env.toTypedArray(),
        2_000,
        client,
    ).apply {
        mSessionName = workspace?.name ?: root
    }
}

/**
 * SSH 工作区终端：把 `ssh -tt` 作为 TerminalSession 的子进程，PTY 输入输出直接走 SSH。
 */
private fun createSshTerminalSession(
    context: Context,
    workspace: WorkspaceEntity,
    target: SshTarget,
    client: TerminalSessionClient,
): TerminalSession {
    val sshRunner: SshRunner = GlobalContext.get().get()
    val command = sshRunner.terminalCommand(target)
    val environment = sshRunner.environment()
    val sshDir = File(context.filesDir, "ssh").apply { mkdirs() }
    val shell = environment.shellPath ?: DEFAULT_SHELL
    val systemPath = "/system/bin:/system/xbin:/vendor/bin:/sbin:/bin"
    val path = (environment.pathPrepend + listOf(systemPath, "/usr/bin", "/usr/local/bin"))
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(":")
    val env = buildList {
        add("PATH=$path")
        add("HOME=${sshDir.absolutePath}")
        add("TMPDIR=${sshDir.absolutePath}")
        add("SHELL=$shell")
        add("TERM=xterm-256color")
        add("LANG=C.UTF-8")
        add("LC_ALL=C.UTF-8")
        environment.extraEnv.forEach { (key, value) -> add("$key=$value") }
    }
    return TerminalSession(
        command.binary,
        sshDir.absolutePath,
        command.args.toTypedArray(),
        env.toTypedArray(),
        2_000,
        client,
    ).apply {
        mSessionName = workspace.name
    }
}

/** 终端启动前只保证目录存在；命令环境本身总是可用的（Android 原生 shell） */internal fun prepareWorkspaceTerminalSession(context: Context, root: String) {
    val appContext = context.applicationContext
    val workspaceDir = File(File(appContext.filesDir, "workspaces"), root)
    val repository: WorkspaceRepository = GlobalContext.get().get()
    val workspace = runBlocking { repository.getByRoot(root) }
    val customDir = workspace?.let { it.directory?.takeIf { dir -> dir.startsWith("/") } }
        ?.let { File(it) }
    if (customDir != null) {
        File(customDir, "home").mkdirs()
        File(customDir, "tmp").mkdirs()
    } else {
        File(workspaceDir, "files").mkdirs()
        File(workspaceDir, "home").mkdirs()
        File(workspaceDir, "tmp").mkdirs()
    }
}

private const val DEFAULT_SHELL = "/system/bin/sh"

internal class WorkspaceTerminalSessionClient(
    private val context: Context,
    private val onTitleUpdated: (String?) -> Unit,
    private val onFinished: () -> Unit,
) : TerminalSessionClient {
    var terminalView: TerminalView? = null

    override fun onTextChanged(changedSession: TerminalSession) {
        terminalView?.onScreenUpdated()
    }

    override fun onTitleChanged(changedSession: TerminalSession) {
        onTitleUpdated(changedSession.title)
    }

    override fun onSessionFinished(finishedSession: TerminalSession) {
        terminalView?.onScreenUpdated()
        onFinished()
    }

    override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("terminal", text))
    }

    override fun onPasteTextFromClipboard(session: TerminalSession) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            ?: return
        val bytes = text.toByteArray()
        session.write(bytes, 0, bytes.size)
    }

    override fun onBell(session: TerminalSession) = Unit

    override fun onColorsChanged(session: TerminalSession) {
        terminalView?.invalidate()
    }

    override fun onTerminalCursorStateChange(state: Boolean) {
        terminalView?.invalidate()
    }

    override fun getTerminalCursorStyle(): Int =
        TerminalEmulator.DEFAULT_TERMINAL_CURSOR_STYLE

    override fun logError(tag: String, message: String) {
        Log.e(tag, message)
    }

    override fun logWarn(tag: String, message: String) {
        Log.w(tag, message)
    }

    override fun logInfo(tag: String, message: String) {
        Log.i(tag, message)
    }

    override fun logDebug(tag: String, message: String) {
        Log.d(tag, message)
    }

    override fun logVerbose(tag: String, message: String) {
        Log.v(tag, message)
    }

    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) {
        Log.e(tag, message, e)
    }

    override fun logStackTrace(tag: String, e: Exception) {
        Log.e(tag, "Terminal error", e)
    }
}

internal class WorkspaceTerminalViewClient(
    private val context: Context,
) : TerminalViewClient {
    var terminalView: TerminalView? = null
    var controlDown: Boolean = false
    var altDown: Boolean = false

    override fun onScale(scale: Float): Float = scale.coerceIn(0.8f, 1.25f)

    override fun onSingleTapUp(e: MotionEvent) {
        if (openUrlAtTap(e)) return
        focusAndShowKeyboard()
    }

    /**
     * 检测点击位置是否落在一个 URL 上, 是则用浏览器打开并返回 true.
     * TerminalView 0.118.0 没有内置链接点击, 这里基于 getColumnAndRow() + 屏幕缓冲文本自行实现,
     * 并通过 getLineWrap() 还原被软换行拆开的长 URL.
     */
    private fun openUrlAtTap(e: MotionEvent): Boolean {
        val view = terminalView ?: return false
        if (view.isSelectingText) return false
        val emulator = view.mEmulator ?: return false
        val screen = emulator.getScreen()
        val columns = emulator.mColumns
        val columnAndRow = view.getColumnAndRow(e, true)
        val column = columnAndRow[0]
        val row = columnAndRow[1]
        val rows = emulator.mRows
        val minAccessibleRow = -screen.activeTranscriptRows
        val maxAccessibleRow = rows - 1
        if (column < 0 || column >= columns) return false
        if (row < minAccessibleRow || row > maxAccessibleRow) return false

        // 向上/向下扩展到完整逻辑行(被软换行拆开的行 mLineWrap 为 true).
        // 限制最多扩展 URL_MAX_WRAP_ROWS 行: 真实 URL 跨不了这么多行, 同时避免连续无换行的
        // 长输出导致单次点击遍历整个 transcript.
        val minRow = (row - URL_MAX_WRAP_ROWS).coerceAtLeast(minAccessibleRow)
        val maxRow = (row + URL_MAX_WRAP_ROWS).coerceAtMost(maxAccessibleRow)
        var startRow = row
        while (startRow > minRow && screen.getLineWrap(startRow - 1)) startRow--
        var endRow = row
        while (endRow < maxRow && screen.getLineWrap(endRow)) endRow++

        val line = StringBuilder()
        var tapIndex = -1
        for (r in startRow..endRow) {
            if (r == row) {
                // 用 [0, column] 这段文本的长度精确换算点击字符在本行内的下标, 避免宽字符错位
                tapIndex = line.length + (screen.getSelectedText(0, r, column, r).length - 1).coerceAtLeast(0)
            }
            line.append(screen.getSelectedText(0, r, columns - 1, r))
        }
        if (tapIndex < 0) return false

        val match = URL_REGEX.findAll(line).firstOrNull { tapIndex in it.range } ?: return false
        val url = match.value.trimEnd(*URL_TRAILING_TRIM)
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrElse {
            Log.w("WorkspaceTerminal", "Failed to open url: $url", it)
            false
        }
    }

    fun focusAndShowKeyboard() {
        val view = terminalView ?: return
        val inputMethodManager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        view.post {
            view.requestFocus()
            inputMethodManager.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun shouldBackButtonBeMappedToEscape(): Boolean = false

    override fun shouldEnforceCharBasedInput(): Boolean = true

    override fun shouldUseCtrlSpaceWorkaround(): Boolean = false

    override fun isTerminalViewSelected(): Boolean = true

    override fun copyModeChanged(copyMode: Boolean) = Unit

    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean = false

    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false

    override fun onLongPress(event: MotionEvent): Boolean = false

    override fun readControlKey(): Boolean = controlDown

    override fun readAltKey(): Boolean = altDown

    override fun readShiftKey(): Boolean = false

    override fun readFnKey(): Boolean = false

    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean = false

    override fun onEmulatorSet() = Unit

    override fun logError(tag: String, message: String) {
        Log.e(tag, message)
    }

    override fun logWarn(tag: String, message: String) {
        Log.w(tag, message)
    }

    override fun logInfo(tag: String, message: String) {
        Log.i(tag, message)
    }

    override fun logDebug(tag: String, message: String) {
        Log.d(tag, message)
    }

    override fun logVerbose(tag: String, message: String) {
        Log.v(tag, message)
    }

    override fun logStackTraceWithMessage(tag: String, message: String, e: Exception) {
        Log.e(tag, message, e)
    }

    override fun logStackTrace(tag: String, e: Exception) {
        Log.e(tag, "Terminal view error", e)
    }
}

private const val WORKSPACE_DIR = "/workspace"
private const val SKILLS_DIR = "/skills"
private const val BUILTIN_SKILLS_DIR = "/builtin_skills"

// 一个 URL 最多还原跨越的软换行行数(向上/向下各算), 足够覆盖任意真实 URL
private const val URL_MAX_WRAP_ROWS = 50

private val URL_REGEX =
    Regex("""(https?|ftp)://[\w\-._~:/?#\[\]@!$&'()*+,;=%]+""", RegexOption.IGNORE_CASE)

// 终端里 URL 后面常跟标点(行尾句号、被括号包裹等), 打开前去掉这些结尾字符
private val URL_TRAILING_TRIM = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'', '"')

private fun Context.activeDnsServers(): List<String> {
    val connectivityManager =
        getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return emptyList()
    val network = connectivityManager.activeNetwork ?: return emptyList()
    return connectivityManager.getLinkProperties(network)
        ?.dnsServers
        ?.mapNotNull { it.hostAddress }
        .orEmpty()
}
