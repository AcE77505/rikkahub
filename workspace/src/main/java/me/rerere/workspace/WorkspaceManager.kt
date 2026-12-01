package me.rerere.workspace

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * 工作区文件与命令的门面。
 *
 * 磁盘布局（[baseDir] 通常是 `files/workspaces/`）：
 * ```
 * <root>/
 *   files/     # 默认工作区目录（未指定 directory 时使用）
 *   home/      # HOME，工作区私有
 *   tmp/       # TMPDIR，工作区私有
 *   linux/     # PRoot Linux rootfs
 * ```
 *
 * 指定了自定义工作区目录时，工作目录、HOME 与 TMPDIR 都放到该目录下
 * （`<directory>/home`、`<directory>/tmp`），未指定时仍使用上面的默认布局。
 */
class WorkspaceManager(
    private val baseDir: File,
    private val config: WorkspaceConfig = WorkspaceConfig(),
    private val shellRunner: WorkspaceShellRunner = HostShellRunner(),
    /** 随 APK 打包的内置命令目录（如 obscura），总是排在 PATH 最前面 */
    private val extraPathPrepend: () -> List<String> = { emptyList() },
    private val prootShellRunner: WorkspaceShellRunner? = null,
    private val bindMounts: () -> List<WorkspaceBindMount> = { emptyList() },
) {
    private val fileSystem = WorkspaceFileSystem(config)

    /** 工具链 bin 与内置命令目录合并后的 PATH 前缀 */
    private fun pathPrepend(toolchain: ToolchainEnvironment?): List<String> =
        (extraPathPrepend() + toolchain?.pathPrepend.orEmpty()).filter { it.isNotBlank() }

    init {
        baseDir.mkdirs()
    }

    fun ensureWorkspace(root: String, directory: String? = null): File {
        val dir = workspaceDir(root)
        // 使用自定义目录时不再创建默认 files/，避免旧沙箱目录被重新写活
        if (customDir(directory) == null) filesDir(root).mkdirs()
        homeDir(root, directory).mkdirs()
        tempDir(root, directory).mkdirs()
        return dir
    }

    fun workspaceDir(root: String): File {
        requireValidRoot(root)
        return File(baseDir, root)
    }

    fun linuxDir(root: String): File = File(workspaceDir(root), LINUX_DIR)

    fun hasRootfs(root: String): Boolean = isUsableRootfs(linuxDir(root))

    fun rootfsShell(root: String): String = rootfsShell(linuxDir(root))

    fun layout(extraMounts: List<WorkspaceBindMount> = emptyList()): WorkspaceLayout {
        val mounts = mountsOf(extraMounts)
        val (writable, approval) = mounts.partition { it.writable }
        return WorkspaceLayout(
            workspaceDir = ROOTFS_WORKSPACE_DIR,
            writableRoots = listOf(ROOTFS_WORKSPACE_DIR, "/tmp") + writable.map { it.target.trimEnd('/') },
            approvalRoots = approval.map { it.target.trimEnd('/') },
        )
    }

    fun ensureLinuxWorkspace(root: String, directory: String? = null): File {
        ensureWorkspace(root, directory)
        linuxDir(root).mkdirs()
        return linuxDir(root)
    }

    fun executeRootfsCommand(
        root: String,
        command: String,
        cwd: String = "",
        directory: String? = null,
        overtimeMillis: Long = WorkspaceShellContext.DEFAULT_OVERTIME_MILLIS,
        autoStopOnOvertime: Boolean = false,
        stdin: ByteArray? = null,
        toolchain: ToolchainEnvironment? = null,
        overflowFileName: String? = null,
        onOvertime: (() -> Unit)? = null,
        extraMounts: List<WorkspaceBindMount> = emptyList(),
    ): WorkspaceCommandResult {
        require(command.isNotBlank()) { "Command is required" }
        require(hasRootfs(root)) { "Rootfs is not installed" }
        val filesDir = targetDir(root, directory).apply { mkdirs() }
        val workingDir = fileSystem.resolve(filesDir, cwd)
        require(workingDir.exists() && workingDir.isDirectory) { "Working directory does not exist: $cwd" }
        val tempDir = tempDir(root, directory).apply { mkdirs() }
        val context = WorkspaceShellContext(
            root = root,
            command = command,
            cwd = cwd,
            workingDir = workingDir,
            homeDir = homeDir(root, directory).apply { mkdirs() },
            tempDir = tempDir,
            overtimeMillis = overtimeMillis,
            autoStopOnOvertime = autoStopOnOvertime,
            extraEnv = toolchain?.extraEnv.orEmpty(),
            pathPrepend = pathPrepend(toolchain),
            stdin = stdin,
            overflowFile = overflowFileName?.let { File(tempDir, it) },
            onOvertime = onOvertime,
            linuxDir = linuxDir(root),
            filesDir = filesDir,
            bindMounts = mountsOf(extraMounts + toolchainMounts(toolchain)),
        )
        return (prootShellRunner ?: error("PRoot shell runner is not configured")).execute(context)
    }

    fun startRootfsBackgroundCommand(
        root: String,
        command: String,
        cwd: String,
        id: String,
        directory: String? = null,
        toolchain: ToolchainEnvironment? = null,
        extraMounts: List<WorkspaceBindMount> = emptyList(),
    ): WorkspaceBackgroundCommand {
        require(hasRootfs(root)) { "Rootfs is not installed" }
        val filesDir = targetDir(root, directory).apply { mkdirs() }
        val workingDir = fileSystem.resolve(filesDir, cwd)
        require(workingDir.exists() && workingDir.isDirectory) { "Working directory does not exist: $cwd" }
        val context = WorkspaceShellContext(
            root = root,
            command = command,
            cwd = cwd,
            workingDir = workingDir,
            homeDir = homeDir(root, directory).apply { mkdirs() },
            tempDir = tempDir(root, directory).apply { mkdirs() },
            overtimeMillis = 0,
            extraEnv = toolchain?.extraEnv.orEmpty(),
            pathPrepend = pathPrepend(toolchain),
            linuxDir = linuxDir(root),
            filesDir = filesDir,
            bindMounts = mountsOf(extraMounts + toolchainMounts(toolchain)),
        )
        return (prootShellRunner ?: error("PRoot shell runner is not configured")).startBackground(context, id)
    }

    fun terminalLaunch(
        root: String,
        directory: String? = null,
        toolchain: ToolchainEnvironment? = null,
        extraMounts: List<WorkspaceBindMount> = emptyList(),
    ): WorkspaceTerminalLaunch? {
        ensureLinuxWorkspace(root, directory)
        val mounts = mountsOf(extraMounts + toolchainMounts(toolchain))
        return (prootShellRunner ?: return null).terminalLaunch(
            WorkspaceTerminalContext(
                filesDir = targetDir(root, directory),
                linuxDir = linuxDir(root),
                tempDir = tempDir(root, directory),
                bindMounts = mounts,
                extraEnv = toolchain?.extraEnv.orEmpty(),
                pathPrepend = pathPrepend(toolchain),
            )
        )
    }

    fun rootfsFile(root: String, path: String, directory: String? = null): File {
        require(path.startsWith("/")) { "Rootfs path must be absolute: $path" }
        val normalized = path.trimEnd('/').ifBlank { "/" }
        KERNEL_FS_MOUNTS.firstOrNull { normalized == it || normalized.startsWith("$it/") }?.let {
            error("$it is a kernel filesystem and cannot be read as a file, use workspace_shell instead")
        }
        mountsOf(emptyList()).sortedByDescending { it.target.trimEnd('/').length }.forEach { mount ->
            val target = mount.target.trimEnd('/')
            if (normalized == target || normalized.startsWith("$target/")) {
                return fileSystem.resolve(mount.source, normalized.removePrefix(target).trimStart('/'))
            }
        }
        if (normalized == ROOTFS_WORKSPACE_DIR || normalized.startsWith("$ROOTFS_WORKSPACE_DIR/")) {
            return fileSystem.resolve(
                targetDir(root, directory),
                normalized.removePrefix(ROOTFS_WORKSPACE_DIR).trimStart('/'),
            )
        }
        return fileSystem.resolve(linuxDir(root), normalized.trimStart('/'))
    }

    private fun mountsOf(extraMounts: List<WorkspaceBindMount>): List<WorkspaceBindMount> =
        bindMounts() + extraMounts

    private fun toolchainMounts(toolchain: ToolchainEnvironment?): List<WorkspaceBindMount> =
        toolchain?.takeIf { it.usable }?.let {
            listOf(WorkspaceBindMount(it.prefixDir, it.prefixDir.absolutePath))
        }.orEmpty()

    /** 默认工作区目录（未指定自定义目录时） */
    fun filesDir(root: String): File = File(workspaceDir(root), FILES_DIR)

    /**
     * 工作区 HOME。
     *
     * 指定了自定义目录时，HOME 跟着工作区目录走（`<directory>/home`），
     * 否则仍在 app 私有目录 `workspaces/<root>/home`。
     */
    fun homeDir(root: String, directory: String? = null): File =
        File(customDir(directory) ?: workspaceDir(root), HOME_DIR)

    /**
     * 工作区 TMPDIR。
     *
     * 与 [homeDir] 一样，指定自定义目录时用 `<directory>/tmp`，
     * 这样临时文件、后台命令日志和输出溢出文件不会再落到默认目录。
     */
    fun tempDir(root: String, directory: String? = null): File =
        File(customDir(directory) ?: workspaceDir(root), TEMP_DIR)

    /** 自定义工作区目录；未指定或不是绝对路径时返回 null */
    private fun customDir(directory: String?): File? {
        val custom = directory?.trim().orEmpty()
        return if (custom.startsWith("/")) File(custom) else null
    }

    /**
     * 工作区实际目录：[directory] 非空且是绝对路径时用它，否则回落到默认 [filesDir]。
     *
     * 这里不做存在性校验，调用方（Repository / UI）负责校验提示；
     * 命令与文件读写前会 [File.mkdirs] 兜底。
     */
    fun targetDir(root: String, directory: String? = null): File {
        val custom = directory?.trim().orEmpty()
        return if (custom.startsWith("/")) File(custom) else filesDir(root)
    }

    fun deleteWorkspace(root: String): Boolean = workspaceDir(root).deleteRecursively()

    fun listFiles(root: String, path: String = "", directory: String? = null): List<WorkspaceFileEntry> =
        fileSystem.list(targetDir(root, directory), path)

    fun readText(
        root: String,
        path: String,
        directory: String? = null,
        charset: Charset = StandardCharsets.UTF_8,
    ): String = fileSystem.readText(targetDir(root, directory), path, charset)

    fun writeText(
        root: String,
        path: String,
        text: String,
        directory: String? = null,
        overwrite: Boolean = true,
        charset: Charset = StandardCharsets.UTF_8,
    ): WorkspaceFileEntry =
        fileSystem.writeText(targetDir(root, directory), path, text, overwrite, charset)

    fun importFile(
        root: String,
        destinationPath: String,
        fileName: String,
        inputStream: InputStream,
        directory: String? = null,
    ): WorkspaceFileEntry {
        val targetPath = if (destinationPath.isBlank()) fileName else "$destinationPath/$fileName"
        return fileSystem.importBytes(targetDir(root, directory), targetPath, inputStream)
    }

    fun fileSize(root: String, path: String, directory: String? = null): Long {
        val file = fileSystem.resolve(targetDir(root, directory), path)
        require(file.exists()) { "File does not exist: $path" }
        require(file.isFile) { "Path is not a file: $path" }
        return file.length()
    }

    fun resolveFile(root: String, path: String, directory: String? = null): File {
        val file = fileSystem.resolve(targetDir(root, directory), path)
        require(file.exists()) { "File does not exist: $path" }
        require(file.isFile) { "Path is not a file: $path" }
        return file
    }

    fun exportFile(
        root: String,
        path: String,
        outputStream: OutputStream,
        directory: String? = null,
    ) {
        val file = fileSystem.resolve(targetDir(root, directory), path)
        require(file.exists()) { "File does not exist: $path" }
        require(file.isFile) { "Path is not a file: $path" }
        outputStream.use { out -> file.inputStream().use { it.copyTo(out) } }
    }

    fun deleteFile(
        root: String,
        path: String,
        recursive: Boolean = false,
        directory: String? = null,
    ): Boolean = fileSystem.delete(targetDir(root, directory), path, recursive)

    fun moveFile(
        root: String,
        source: String,
        target: String,
        overwrite: Boolean = false,
        directory: String? = null,
    ): WorkspaceFileEntry = fileSystem.move(targetDir(root, directory), source, target, overwrite)

    fun glob(
        root: String,
        pattern: String,
        path: String = "",
        directory: String? = null,
    ): List<WorkspaceFileEntry> = fileSystem.glob(targetDir(root, directory), pattern, path)

    fun grep(
        root: String,
        query: String,
        path: String = "",
        regex: Boolean = false,
        ignoreCase: Boolean = true,
        includeGlob: String? = null,
        directory: String? = null,
    ): List<WorkspaceSearchMatch> =
        fileSystem.grep(targetDir(root, directory), query, path, regex, ignoreCase, includeGlob)

    fun executeCommand(
        root: String,
        command: String,
        cwd: String = "",
        directory: String? = null,
        overtimeMillis: Long = WorkspaceShellContext.DEFAULT_OVERTIME_MILLIS,
        autoStopOnOvertime: Boolean = false,
        stdin: ByteArray? = null,
        toolchain: ToolchainEnvironment? = null,
        overflowFileName: String? = null,
        onOvertime: (() -> Unit)? = null,
    ): WorkspaceCommandResult {
        require(command.isNotBlank()) { "Command is required" }
        val workspaceDir = targetDir(root, directory).also { it.mkdirs() }
        val workingDir = fileSystem.resolve(workspaceDir, cwd)
        require(workingDir.exists()) { "Working directory does not exist: $cwd" }
        require(workingDir.isDirectory) { "Working path is not a directory: $cwd" }

        val tempDir = tempDir(root, directory).also { it.mkdirs() }
        val wrappedCommand = if (toolchain?.shellPath != null) {
            // 有 bash 时用它执行，保留命令文本原样（位置参数传入，避免二次转义）
            "${toolchain.shellPath.shellQuote()} -lc ${command.shellQuote()}"
        } else {
            command
        }

        return shellRunner.execute(
            WorkspaceShellContext(
                root = root,
                command = wrappedCommand,
                cwd = cwd,
                workingDir = workingDir,
                homeDir = homeDir(root, directory),
                tempDir = tempDir,
                overtimeMillis = overtimeMillis,
                autoStopOnOvertime = autoStopOnOvertime,
                extraEnv = toolchain?.extraEnv.orEmpty(),
                pathPrepend = pathPrepend(toolchain),
                stdin = stdin,
                overflowFile = overflowFileName?.let { File(tempDir, it) },
                onOvertime = onOvertime,
            )
        )
    }

    private fun requireValidRoot(root: String) {
        require(root.isValidRootName()) {
            "Invalid workspace root name: $root"
        }
    }

    /**
     * 在任意目录里执行命令，不要求它是某个工作区的 root。
     *
     * 用于「没有声明任何工作区」时的沙箱 shell：HOME 指向 [dir] 本身，
     * TMPDIR 用 `dir/.tmp`，因此命令的默认落点和文件工具保持一致。
     */
    fun executeCommandIn(
        dir: File,
        command: String,
        cwd: String = "",
        overtimeMillis: Long = WorkspaceShellContext.DEFAULT_OVERTIME_MILLIS,
        autoStopOnOvertime: Boolean = false,
        stdin: ByteArray? = null,
        toolchain: ToolchainEnvironment? = null,
        overflowFileName: String? = null,
        onOvertime: (() -> Unit)? = null,
    ): WorkspaceCommandResult {
        require(command.isNotBlank()) { "Command is required" }
        val base = dir.apply { mkdirs() }
        val workingDir = fileSystem.resolve(base, cwd)
        require(workingDir.exists()) { "Working directory does not exist: $cwd" }
        require(workingDir.isDirectory) { "Working path is not a directory: $cwd" }

        val tempDir = File(base, ".tmp").apply { mkdirs() }
        val wrappedCommand = if (toolchain?.shellPath != null) {
            "${toolchain.shellPath.shellQuote()} -lc ${command.shellQuote()}"
        } else {
            command
        }

        return shellRunner.execute(
            WorkspaceShellContext(
                root = "",
                command = wrappedCommand,
                cwd = cwd,
                workingDir = workingDir,
                homeDir = base,
                tempDir = tempDir,
                overtimeMillis = overtimeMillis,
                autoStopOnOvertime = autoStopOnOvertime,
                extraEnv = toolchain?.extraEnv.orEmpty(),
                pathPrepend = pathPrepend(toolchain),
                stdin = stdin,
                overflowFile = overflowFileName?.let { File(tempDir, it) },
                onOvertime = onOvertime,
            )
        )
    }

    /**
     * 启动后台命令。返回的命令对象持有进程与日志文件，调用方负责读取输出和终止。
     *
     * 环境与前台命令一致（termex 工具链的 PATH / LD_LIBRARY_PATH），日志写在工作区 TMPDIR。
     */
    fun startBackgroundCommand(
        root: String,
        command: String,
        cwd: String = "",
        directory: String? = null,
        toolchain: ToolchainEnvironment? = null,
        id: String,
    ): WorkspaceBackgroundCommand {
        require(command.isNotBlank()) { "Command is required" }
        val workspaceDir = targetDir(root, directory).also { it.mkdirs() }
        val workingDir = fileSystem.resolve(workspaceDir, cwd)
        require(workingDir.exists()) { "Working directory does not exist: $cwd" }
        require(workingDir.isDirectory) { "Working path is not a directory: $cwd" }
        val tempDir = tempDir(root, directory).also { it.mkdirs() }
        return shellRunner.startBackground(
            WorkspaceShellContext(
                root = root,
                command = backgroundCommand(command, toolchain),
                cwd = cwd,
                workingDir = workingDir,
                homeDir = homeDir(root, directory),
                tempDir = tempDir,
                overtimeMillis = 0,
                extraEnv = toolchain?.extraEnv.orEmpty(),
                pathPrepend = pathPrepend(toolchain),
            ),
            id,
        )
    }

    /** 在任意目录（沙箱）启动后台命令，目录与环境约定同 [executeCommandIn] */
    fun startBackgroundCommandIn(
        dir: File,
        command: String,
        cwd: String = "",
        toolchain: ToolchainEnvironment? = null,
        id: String,
    ): WorkspaceBackgroundCommand {
        require(command.isNotBlank()) { "Command is required" }
        val base = dir.apply { mkdirs() }
        val workingDir = fileSystem.resolve(base, cwd)
        require(workingDir.exists()) { "Working directory does not exist: $cwd" }
        require(workingDir.isDirectory) { "Working path is not a directory: $cwd" }
        val tempDir = File(base, ".tmp").apply { mkdirs() }
        return shellRunner.startBackground(
            WorkspaceShellContext(
                root = "",
                command = backgroundCommand(command, toolchain),
                cwd = cwd,
                workingDir = workingDir,
                homeDir = base,
                tempDir = tempDir,
                overtimeMillis = 0,
                extraEnv = toolchain?.extraEnv.orEmpty(),
                pathPrepend = pathPrepend(toolchain),
            ),
            id,
        )
    }

    private fun backgroundCommand(command: String, toolchain: ToolchainEnvironment?): String =
        if (toolchain?.shellPath != null) {
            "${toolchain.shellPath.shellQuote()} -lc ${command.shellQuote()}"
        } else {
            command
        }

    /** 清理工作区宿主机与 rootfs 内的临时目录，不触碰工作区文件或 HOME。 */
    fun cleanupAllTempDirs() {
        val roots = baseDir.listFiles()?.filter { it.isDirectory } ?: return
        for (dir in roots) {
            val root = dir.name
            if (!root.isValidRootName()) continue
            tempDir(root).let { if (it.exists()) it.deleteRecursively() }
            listOf("tmp", "var/tmp").forEach { path ->
                File(linuxDir(root), path).let { if (it.exists()) it.deleteRecursively() }
            }
        }
    }

    companion object {
        private const val FILES_DIR = "files"
        private const val HOME_DIR = "home"
        private const val TEMP_DIR = "tmp"
        private const val LINUX_DIR = "linux"
        const val ROOTFS_WORKSPACE_DIR = "/workspace"
        const val ROOTFS_HOME_DIR = "/root"
        val KERNEL_FS_MOUNTS = listOf("/dev", "/proc", "/sys")
        fun isUsableRootfs(linuxDir: File): Boolean =
            linuxDir.isDirectory && File(linuxDir, "bin/sh").exists()

        fun rootfsShell(linuxDir: File): String =
            if (File(linuxDir, "bin/bash").exists()) "/bin/bash" else "/bin/sh"

        /**
         * 工作区目录名 = 用户输入的工作区名，因此要允许中文等 Unicode 字符。
         *
         * 只拒绝会造成路径穿越或文件系统异常的内容：路径分隔符、NUL、控制字符，
         * 以及 `.` / `..` 这两个特殊目录名。
         */
        private val ROOT_NAME_REGEX = Regex("""[^/\\\u0000-\u001F]+""")

        /** 名称是否可以直接当目录名用 */
        fun String.isValidRootName(): Boolean =
            isNotBlank() && this != "." && this != ".." && matches(ROOT_NAME_REGEX)

        /** 把工作区名规整成可用的目录名；无法转换时返回 null */
        fun toRootName(name: String): String? {
            val cleaned = name.trim()
                .replace('/', '_')
                .replace('\\', '_')
                .filterNot { it.code < 0x20 }
                .trim()
                .trimEnd('.')
            return cleaned.takeIf { it.isValidRootName() }
        }
    }
}

internal fun String.shellQuote(): String = "'" + replace("'", "'\"'\"'") + "'"
