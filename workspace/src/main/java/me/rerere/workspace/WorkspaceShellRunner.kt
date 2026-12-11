package me.rerere.workspace

import android.os.Build
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset

interface WorkspaceShellRunner {
    fun execute(context: WorkspaceShellContext): WorkspaceCommandResult

    /**
     * 启动后台命令，stdout/stderr 合并写入日志文件。
     *
     * 只为本地工作区实现；远程工作区由调用方直接拒绝。
     */
    fun startBackground(context: WorkspaceShellContext, id: String): WorkspaceBackgroundCommand =
        throw UnsupportedOperationException("Background commands are not supported by this shell")

    fun terminalLaunch(context: WorkspaceTerminalContext): WorkspaceTerminalLaunch? = null
}

/**
 * 一次 shell 执行的上下文。Host runner 使用 Android 原生 shell；PRoot runner 使用 Linux rootfs。
 * 启用 Linux 工具链时由 [ToolchainEnvironment] 给出 [extraEnv] 与 [pathPrepend]。
 */
data class WorkspaceShellContext(
    val root: String,
    val command: String,
    /** 相对工作区目录的 cwd，仅用于展示 */
    val cwd: String,
    /** 解析后的绝对工作目录 */
    val workingDir: File,
    /** 工作区私有 HOME */
    val homeDir: File,
    /** 工作区私有 TMPDIR */
    val tempDir: File,
    /**
     * 超时提示阈值（毫秒）。<= 0 表示无限制：既不提示也不自动停止。
     * 语义是「软阈值」—— 超过它默认只是通知，命令继续执行。
     */
    val overtimeMillis: Long = DEFAULT_OVERTIME_MILLIS,
    /** 超过阈值后是否自动停止整个进程组（等价于旧版硬超时行为） */
    val autoStopOnOvertime: Boolean = false,
    /** 额外环境变量；非空时整体替换默认环境（用于注入工具链 PREFIX / LD_LIBRARY_PATH） */
    val extraEnv: Map<String, String> = emptyMap(),
    /** 追加到 PATH 最前面的目录，用于让工具链的 bin 优先命中 */
    val pathPrepend: List<String> = emptyList(),
    val stdin: ByteArray? = null,
    /** 输出溢出文件；超出 [maxOutputChars] 的部分流式写入它，避免丢弃也避免 OOM */
    val overflowFile: File? = null,
    val maxOutputChars: Int = MAX_OUTPUT_CHARS,
    /** 首次超过 [overtimeMillis] 时回调一次，用于通知用户命令仍在运行 */
    val onOvertime: (() -> Unit)? = null,
    val linuxDir: File = workingDir,
    val filesDir: File = workingDir,
    val bindMounts: List<WorkspaceBindMount> = emptyList(),
    /** PRoot 兼容模式：旧内核/内核限制严格时置 PROOT_NO_SECCOMP=1。默认关闭。 */
    val shellCompatibilityMode: Boolean = false,
) {
    companion object {
        const val DEFAULT_OVERTIME_MILLIS = 30_000L
    }
}

class HostShellRunner : WorkspaceShellRunner {
    override fun execute(context: WorkspaceShellContext): WorkspaceCommandResult {
        context.workingDir.mkdirs()
        context.homeDir.mkdirs()
        context.tempDir.mkdirs()
        val process = ProcessBuilder(defaultShell(), "-c", context.command)
            .directory(context.workingDir)
            .redirectErrorStream(false)
            .apply { environment().putAll(context.environment()) }
            .start()
        return process.readResult(context)
    }

    override fun startBackground(context: WorkspaceShellContext, id: String): WorkspaceBackgroundCommand {
        context.workingDir.mkdirs()
        context.homeDir.mkdirs()
        context.tempDir.mkdirs()
        val logFile = File(context.tempDir, "background-$id.log").apply { delete() }
        val process = ProcessBuilder(defaultShell(), "-c", context.command)
            .directory(context.workingDir)
            .redirectErrorStream(true)
            .apply { environment().putAll(context.environment()) }
            .start()
        // 合并后的输出持续写入日志；进程结束时读取端自然关闭
        Thread {
            runCatching {
                process.inputStream.use { input ->
                    logFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        return LocalBackgroundCommand(process, logFile, logFile.absolutePath)
    }

    private fun defaultShell(): String =
        if (File("/system/bin/sh").exists()) "/system/bin/sh" else "/bin/sh"

    companion object {
        val shellPath: String
            get() = if (File("/system/bin/sh").exists()) "/system/bin/sh" else "/bin/sh"
    }
}

/** 计算子进程最终的环境变量表：系统 PATH 在前（保证 sh 与 toybox 可用），工具链目录随后 */
internal fun WorkspaceShellContext.environment(): Map<String, String> {
    val systemPath = listOf("/system/bin", "/system/xbin", "/vendor/bin", "/sbin", "/bin")
        .distinct()
        .joinToString(":")
    val path = (pathPrepend + listOf(systemPath, "/usr/bin", "/usr/local/bin"))
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(":")
    val base = buildMap {
        put("PATH", path)
        put("HOME", homeDir.absolutePath)
        put("TMPDIR", tempDir.absolutePath)
        put("PWD", workingDir.absolutePath)
        put("SHELL", "/system/bin/sh")
        put("TERM", "xterm-256color")
        put("LANG", "C.UTF-8")
        put("LC_ALL", "C.UTF-8")
        // 非交互执行约定, 抑制各类 CLI 的交互行为 (确认提示/分页器/颜色转义)
        put("CI", "true")
        put("NO_COLOR", "1")
        put("PAGER", "cat")
    }
    return base + extraEnv
}

// 单个流保留的最大字符数, 防止命令疯狂输出导致 OOM 或撑爆 LLM 上下文
const val MAX_OUTPUT_CHARS = 128 * 1024

private const val POLL_INTERVAL_MILLIS = 200L

/** 结束后台命令时扫描进程树的轮数: 扫描与结束之间命令可能又派生了新进程 */
private const val KILL_TREE_ROUNDS = 2

fun Process.readResult(
    context: WorkspaceShellContext,
    stdinOverride: ByteArray? = null,
    terminate: Process.() -> Unit = { killProcessGroup() },
): WorkspaceCommandResult {
    val overflowFile = context.overflowFile
    val stdout = StreamCollector(inputStream, context.maxOutputChars, overflowFile)
    val stderr = StreamCollector(errorStream, context.maxOutputChars, null)
    val stdinBytes = stdinOverride ?: context.stdin
    val stdinWriter = stdinBytes?.let { bytes -> StreamWriter(outputStream, bytes) }
    if (stdinWriter == null) {
        // 没有 stdin 输入时立即关闭管道, 让子进程读到 EOF;
        // 否则 cat/gh/kubectl 等按 isatty 判断的工具会把这根永不写入的管道当成待输入流而永久阻塞
        closeQuietly()
    }
    val overtimeMillis = context.overtimeMillis
    val hasThreshold = overtimeMillis > 0
    try {
        var finished = false
        var timedOut = false
        val deadline = if (hasThreshold) System.currentTimeMillis() + overtimeMillis else Long.MAX_VALUE
        var notified = false
        while (true) {
            if (hasExited()) {
                finished = true
                break
            }
            if (!hasThreshold || notified || System.currentTimeMillis() < deadline) continue
            notified = true
            runCatching { context.onOvertime?.invoke() }
            if (context.autoStopOnOvertime) {
                terminate()
                timedOut = true
                break
            }
        }
        if (timedOut) terminate()
        stdinWriter?.join(1_000)
        stdout.join(1_000)
        stderr.join(1_000)
        return WorkspaceCommandResult(
            exitCode = if (finished) runCatching { exitValue() }.getOrDefault(-1) else -1,
            stdout = stdout.text(),
            stderr = stderr.text(),
            timedOut = timedOut,
            truncated = stdout.truncated || stderr.truncated,
            fullOutputPath = stdout.overflowPath(),
        )
    } catch (e: InterruptedException) {
        // 调用方线程被中断（如协程取消时的 runInterruptible），杀掉整个进程组避免孙进程继续执行
        terminate()
        // 进程被杀后 stdout/stderr 会关闭, 这里 join 回收两个采集线程, 避免每次取消泄漏一对线程
        stdinWriter?.join(1_000)
        stdout.join(1_000)
        stderr.join(1_000)
        throw e
    }
}

/**
 * 结束整个进程组。
 *
 * 命令用 `setsid` 之外的普通方式启动，因此孙进程（`sh -lc "a | b"` 里的 a/b）不在
 * [Process.destroyForcibly] 的覆盖范围内；这里按 /proc 扫一遍把子进程树一并杀掉。
 *
 * 扫两轮：扫描与结束之间命令可能又派生了新进程，第一轮结束后补扫一次，
 * 否则用户点了停止命令还在跑。
 */
internal fun Process.killProcessGroup() {
    val rootPid = pidOrNull()
    if (rootPid != null) {
        repeat(KILL_TREE_ROUNDS) { killTree(rootPid) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Process.destroyForcibly 从 API 26 才有；低版本先 destroy，再按 pid 兜底
            destroyForcibly()
        } else {
            destroy()
            runCatching { android.os.Process.killProcess(rootPid.toInt()) }
        }
    } else {
        destroy()
    }
}

/** 结束 [rootPid] 及其全部后代进程，先杀子进程再杀父进程 */
private fun killTree(rootPid: Long) {
    collectDescendants(rootPid).asReversed().forEach { pid ->
        // 子进程是同 uid 的普通进程，直接按 pid 结束即可
        runCatching { android.os.Process.killProcess(pid.toInt()) }
    }
}

/**
 * 等待最多 [POLL_INTERVAL_MILLIS] 后判断进程是否已退出。
 *
 * `Process.waitFor(timeout, unit)` 从 API 26 才有，这里统一用 `exitValue()` 轮询，
 * 避免低版本上的 NoSuchMethodError。
 */
private fun Process.hasExited(): Boolean {
    Thread.sleep(POLL_INTERVAL_MILLIS)
    return runCatching { exitValue() }.isSuccess
}

/** `Process.pid()` 不在 android.jar 的公开签名里，用反射取，取不到就只结束直接子进程 */
private fun Process.pidOrNull(): Long? = runCatching {
    val method = javaClass.getMethod("pid")
    (method.invoke(this) as? Number)?.toLong()
}.getOrNull()

private fun collectDescendants(rootPid: Long): List<Long> {
    val children = runCatching {
        File("/proc").listFiles()
            .orEmpty()
            .mapNotNull { it.name.toLongOrNull() }
            .mapNotNull { pid ->
                val ppid = runCatching {
                    File("/proc/$pid/stat").readText()
                        .substringAfterLast(')')
                        .trim()
                        .split(' ')
                        .getOrNull(1)
                        ?.toLongOrNull()
                }.getOrNull()
                ppid?.let { it to pid }
            }
            .groupBy({ it.first }, { it.second })
    }.getOrDefault(emptyMap())

    val result = mutableListOf<Long>()
    val queue = ArrayDeque<Long>().apply { add(rootPid) }
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        children[current].orEmpty().forEach { child ->
            if (child !in result) {
                result += child
                queue += child
            }
        }
    }
    return result
}

private fun Process.closeQuietly() {
    try {
        outputStream.close()
    } catch (_: IOException) {
        // 子进程已提前退出导致管道关闭, 忽略
    }
}

internal class StreamWriter(
    private val stream: OutputStream,
    private val bytes: ByteArray,
) {
    private val thread = Thread {
        try {
            stream.use { output ->
                output.write(bytes)
                output.flush()
            }
        } catch (_: IOException) {
            // 子进程提前退出或被强杀时 stdin 可能关闭, 忽略即可, 退出状态会由进程本身返回
        }
    }.apply {
        isDaemon = true
        start()
    }

    fun join(millis: Long) = thread.join(millis)
}

/**
 * 收集单路输出。
 *
 * 超过 [maxChars] 后不再丢弃：若给了 [overflowFile]，溢出部分流式写入该文件，
 * 让模型可以用 head / tail / grep 读回完整输出；没有溢出文件时（stderr）仍然丢弃。
 */
internal class StreamCollector(
    private val stream: InputStream,
    private val maxChars: Int = MAX_OUTPUT_CHARS,
    private val overflowFile: File? = null,
) {
    // 先按字节收集: 远端输出可能是 UTF-8, 也可能是 Windows 中文控制台的 GBK,
    // 必须拿到原始字节才能判断编码, 直接 bufferedReader() 会按 UTF-8 误解码成乱码。
    // 捕获上限取字符上限的 4 倍（UTF-8 单字符最多 4 字节）, 防止疯狂输出撑爆内存。
    private val captured = java.io.ByteArrayOutputStream()
    private val maxCaptureBytes = maxChars * 4
    private var resolved: String? = null

    var truncated = false
        private set

    private val thread = Thread {
        try {
            val buffer = ByteArray(8192)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                // 超出上限后继续读到 EOF，否则管道写满会阻塞子进程导致其无法退出
                synchronized(this) {
                    val room = maxCaptureBytes - captured.size()
                    if (room > 0) captured.write(buffer, 0, minOf(read, room))
                    if (read > room) truncated = true
                }
            }
        } catch (_: IOException) {
            // 进程被强杀（超时/取消）时流会被关闭，阻塞中的 read 会抛 InterruptedIOException 等，
            // 保留已读取的内容即可；不能让异常逃逸，否则会触发线程默认异常处理导致应用崩溃
        }
    }.apply {
        // 设为 daemon: 即使残留 fd 导致 read() 永久阻塞, 也不会阻止 JVM 退出
        isDaemon = true
        start()
    }

    fun join(millis: Long) = thread.join(millis)

    fun text(): String = synchronized(this) {
        resolved ?: run {
            val decoded = decodeOutput(captured.toByteArray())
            val text = if (decoded.length <= maxChars) {
                decoded
            } else {
                truncated = true
                writeOverflow(decoded.substring(maxChars))
                decoded.substring(0, maxChars)
            }
            text.also { resolved = it }
        }
    }

    fun overflowPath(): String? =
        if (truncated && overflowFile != null && overflowFile.isFile) overflowFile.absolutePath else null

    private fun writeOverflow(rest: String) {
        val target = overflowFile ?: return
        runCatching {
            target.parentFile?.mkdirs()
            java.io.OutputStreamWriter(target.outputStream(), Charsets.UTF_8).use { it.write(rest) }
        }
    }
}

/**
 * 解码子进程输出。
 *
 * 优先按 UTF-8 严格解码；不是合法 UTF-8 时退到 GBK——中文 Windows 的
 * cmd.exe / 系统报错用 OEM 代码页（936）输出，按 UTF-8 解就是满屏乱码。
 * 两者都失败时用 UTF-8 宽松解码，保证一定能拿到字符串。
 */
internal fun decodeOutput(raw: ByteArray): String {
    if (raw.isEmpty()) return ""
    val strict = Charsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
    runCatching {
        return strict.decode(java.nio.ByteBuffer.wrap(raw)).toString()
    }
    runCatching {
        return Charset.forName("GBK").newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
            .decode(java.nio.ByteBuffer.wrap(raw)).toString()
    }
    return String(raw, Charsets.UTF_8)
}
