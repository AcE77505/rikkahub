package me.rerere.workspace

import java.io.File
import java.util.UUID

class ProotShellRunner(
    private val nativeLibraryDir: File,
    private val patcher: RootfsPatcher = RootfsPatcher(),
) : WorkspaceShellRunner {
    override fun execute(context: WorkspaceShellContext): WorkspaceCommandResult {
        requireAvailable(context)
        val pidName = "exec-${UUID.randomUUID()}.pid"
        val pidFile = File(context.linuxDir, "tmp/rikkahub/$pidName").apply { parentFile?.mkdirs() }
        val process = processBuilder(
            context,
            commandArgs(context, "/tmp/rikkahub/$pidName"),
        ).start()
        return try {
            process.readResult(context, terminate = { terminateProot(this, pidFile) })
        } finally {
            pidFile.delete()
        }
    }

    override fun startBackground(context: WorkspaceShellContext, id: String): WorkspaceBackgroundCommand {
        requireAvailable(context)
        val rootfsLog = File(context.linuxDir, "tmp/rikkahub/background/$id.log")
        val pidFile = File(context.linuxDir, "tmp/rikkahub/background/$id.pid")
        rootfsLog.parentFile?.mkdirs()
        pidFile.parentFile?.mkdirs()
        val process = processBuilder(context, commandArgs(context, "/tmp/rikkahub/background/$id.pid"))
            .redirectErrorStream(true)
            .redirectOutput(rootfsLog)
            .redirectInput(File("/dev/null"))
            .start()
        return ProotBackgroundCommand(process, rootfsLog, "/tmp/rikkahub/background/$id.log", pidFile)
    }

    override fun terminalLaunch(context: WorkspaceTerminalContext): WorkspaceTerminalLaunch {
        require(WorkspaceManager.isUsableRootfs(context.linuxDir)) { "Rootfs is not installed" }
        patcher.patch(context.linuxDir)
        val shell = WorkspaceManager.rootfsShell(context.linuxDir)
        val args = prootArgs(context.linuxDir, context.filesDir, WorkspaceManager.ROOTFS_WORKSPACE_DIR, context.bindMounts)
        val path = (translatedPaths(context.pathPrepend, context.bindMounts) +
            listOf("/rikkahub/bin", "/usr/local/sbin", "/usr/local/bin", "/usr/sbin", "/usr/bin", "/sbin", "/bin"))
            .distinct()
            .joinToString(":")
        args += listOf(
            "/usr/bin/env",
            "-i",
            "HOME=${WorkspaceManager.ROOTFS_HOME_DIR}",
            "PATH=$path",
            "TERM=xterm-256color",
            "LANG=C.UTF-8",
            "LC_ALL=C.UTF-8",
            *context.extraEnv.filterKeys { it != "PATH" }.map { (key, value) -> "$key=$value" }.toTypedArray(),
            "USER=root",
            "SHELL=$shell",
            shell,
        )
        return WorkspaceTerminalLaunch(
            executable = File(nativeLibraryDir, PROOT_EXEC).absolutePath,
            cwd = context.filesDir.absolutePath,
            args = args,
            env = listOf(
                "PROOT_LOADER=${File(nativeLibraryDir, PROOT_LOADER).absolutePath}",
                "PROOT_TMP_DIR=${context.tempDir.absolutePath}",
                "TMPDIR=${context.tempDir.absolutePath}",
            ) + if (context.shellCompatibilityMode) listOf("PROOT_NO_SECCOMP=1") else emptyList(),
        )
    }

    private fun requireAvailable(context: WorkspaceShellContext) {
        check(WorkspaceManager.isUsableRootfs(context.linuxDir)) { "Rootfs is not installed" }
        check(File(nativeLibraryDir, PROOT_EXEC).isFile) { "proot executable not found" }
        check(File(nativeLibraryDir, PROOT_LOADER).isFile) { "proot loader not found" }
    }

    private fun processBuilder(context: WorkspaceShellContext, args: List<String>): ProcessBuilder {
        context.tempDir.mkdirs()
        patcher.patch(context.linuxDir)
        return ProcessBuilder(args)
            .directory(context.filesDir)
            .apply {
                environment()["PROOT_LOADER"] = File(nativeLibraryDir, PROOT_LOADER).absolutePath
                environment()["PROOT_TMP_DIR"] = context.tempDir.absolutePath
                environment()["TMPDIR"] = context.tempDir.absolutePath
                if (context.shellCompatibilityMode) {
                    environment()["PROOT_NO_SECCOMP"] = "1"
                } else {
                    environment().remove("PROOT_NO_SECCOMP")
                }
            }
    }

    private fun commandArgs(context: WorkspaceShellContext, pidRootfsPath: String): List<String> {
        val cwd = context.cwd.trim('/').let {
            if (it.isEmpty()) WorkspaceManager.ROOTFS_WORKSPACE_DIR else "${WorkspaceManager.ROOTFS_WORKSPACE_DIR}/$it"
        }
        val mountedPathPrepend = translatedPaths(context.pathPrepend, context.bindMounts)
        val path = (mountedPathPrepend + listOf("/usr/local/sbin", "/usr/local/bin", "/usr/sbin", "/usr/bin", "/sbin", "/bin"))
            .distinct().joinToString(":")
        val environment = mutableListOf(
            "/usr/bin/env", "-i",
            "HOME=${WorkspaceManager.ROOTFS_HOME_DIR}",
            "PATH=$path",
            "TERM=xterm-256color",
            "LANG=C.UTF-8",
            "LC_ALL=C.UTF-8",
            "CI=true",
            "NO_COLOR=1",
            "PAGER=cat",
        )
        context.extraEnv.filterKeys { it != "PATH" }.forEach { (key, value) -> environment += "$key=$value" }
        environment += "PATH=$path"
        environment += listOf(
            WorkspaceManager.rootfsShell(context.linuxDir),
            "-l",
            "-c",
            "echo \"\$\$ \$PPID\" > \"\$3\"; cd -- \"\$1\" && eval \"\$2\"",
            "rikkahub",
            cwd,
            context.command,
            pidRootfsPath,
        )
        return listOf(File(nativeLibraryDir, PROOT_EXEC).absolutePath) +
            prootArgs(context.linuxDir, context.filesDir, cwd, context.bindMounts) +
            environment
    }

    private fun translatedPaths(paths: List<String>, mounts: List<WorkspaceBindMount>): List<String> =
        paths.mapNotNull { path ->
            val sourcePath = runCatching { File(path).canonicalPath }.getOrNull() ?: return@mapNotNull null
            mounts.firstNotNullOfOrNull { mount ->
                val source = runCatching { mount.source.canonicalPath.trimEnd('/') }.getOrNull()
                when {
                    source == null -> null
                    sourcePath == source || sourcePath.startsWith("$source/") ->
                        mount.target.trimEnd('/') + sourcePath.removePrefix(source)
                    else -> null
                }
            }
        }

    private fun prootArgs(
        linuxDir: File,
        filesDir: File,
        cwd: String,
        mounts: List<WorkspaceBindMount>,
    ): MutableList<String> = mutableListOf(
        "--root-id", "--link2symlink", "--kill-on-exit",
        "-r", linuxDir.absolutePath,
        "-w", cwd,
        "-b", "${filesDir.absolutePath}:${WorkspaceManager.ROOTFS_WORKSPACE_DIR}",
    ).apply {
        mounts.forEach { mount ->
            mount.source.mkdirs()
            add("-b")
            add("${mount.source.absolutePath}:${mount.target.trimEnd('/')}")
        }
        WorkspaceManager.KERNEL_FS_MOUNTS.forEach { path ->
            if (File(path).exists()) {
                add("-b")
                add(path)
            }
        }
    }

    private companion object {
        const val PROOT_EXEC = "libproot_exec.so"
        const val PROOT_LOADER = "libproot_loader.so"
    }
}

private class ProotBackgroundCommand(
    private val process: Process,
    private val logFile: File,
    override val logPath: String,
    private val pidFile: File,
) : WorkspaceBackgroundCommand {
    override fun waitFor(): Int = process.waitFor()
    override fun outputSize(): Long = logFile.length()
    override fun readOutput(offset: Long, maxBytes: Int): ByteArray =
        java.io.RandomAccessFile(logFile, "r").use { file ->
            val available = (file.length() - offset).coerceAtLeast(0)
            ByteArray(minOf(available, maxBytes.toLong()).toInt()).also {
                file.seek(offset)
                file.readFully(it)
            }
        }

    override fun kill() = terminateProot(process, pidFile)
}
