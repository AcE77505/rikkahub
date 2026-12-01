package me.rerere.workspace

import java.io.File
import java.io.InputStream
import java.io.OutputStream

class LocalWorkspaceBackend(
    private val manager: WorkspaceManager,
    private val root: String,
    private val directory: String? = null,
    private val toolchain: ToolchainEnvironment? = null,
) : WorkspaceBackend {
    override val layout: WorkspaceLayout = manager.layout()

    override fun shell(): String = manager.rootfsShell(root)

    override fun listFiles(area: WorkspaceStorageArea, path: String): List<WorkspaceFileEntry> {
        if (area == WorkspaceStorageArea.FILES) return manager.listFiles(root, path, directory)
        val virtualDir = "/${path.trim('/')}".trimEnd('/').ifBlank { "/" }
        val dir = manager.rootfsFile(root, virtualDir, directory)
        require(dir.isDirectory) { "Path is not a directory: $path" }
        return dir.listFiles().orEmpty().map { file ->
            WorkspaceFileEntry(
                path = if (virtualDir == "/") "/${file.name}" else "$virtualDir/${file.name}",
                name = file.name,
                isDirectory = file.isDirectory,
                sizeBytes = file.length(),
                updatedAt = file.lastModified(),
            )
        }
    }

    override fun readText(path: String): String = manager.readText(root, path, directory)

    override fun writeText(path: String, text: String, overwrite: Boolean): WorkspaceFileEntry =
        manager.writeText(root, path, text, directory, overwrite)

    override fun importFile(
        area: WorkspaceStorageArea,
        destinationPath: String,
        fileName: String,
        inputStream: InputStream,
    ): WorkspaceFileEntry = manager.importFile(root, destinationPath, fileName, inputStream, directory)

    override fun fileSize(area: WorkspaceStorageArea, path: String): Long {
        if (area == WorkspaceStorageArea.FILES) return manager.fileSize(root, path, directory)
        val file = manager.rootfsFile(root, "/${path.trimStart('/')}", directory)
        require(file.isFile) { "Path is not a file: $path" }
        return file.length()
    }

    override fun exportFile(area: WorkspaceStorageArea, path: String, outputStream: OutputStream) {
        val file = if (area == WorkspaceStorageArea.FILES) manager.resolveFile(root, path, directory)
        else manager.rootfsFile(root, "/${path.trimStart('/')}", directory).also {
            require(it.isFile) { "Path is not a file: $path" }
        }
        outputStream.use { output -> file.inputStream().use { it.copyTo(output) } }
    }

    override fun deleteFile(area: WorkspaceStorageArea, path: String, recursive: Boolean): Boolean {
        if (area == WorkspaceStorageArea.FILES) return manager.deleteFile(root, path, recursive, directory)
        val file = manager.rootfsFile(root, "/${path.trimStart('/')}", directory)
        require(file.canonicalPath != manager.linuxDir(root).canonicalPath) { "Cannot delete rootfs" }
        return if (recursive) file.deleteRecursively() else file.delete()
    }

    override fun absoluteFileSize(path: String): Long {
        val file = manager.rootfsFile(root, path, directory)
        require(file.isFile) { "Path is not a file: $path" }
        return file.length()
    }

    override fun exportAbsoluteFile(path: String, outputStream: OutputStream) {
        val file = manager.rootfsFile(root, path, directory)
        require(file.isFile) { "Path is not a file: $path" }
        outputStream.use { output -> file.inputStream().use { it.copyTo(output) } }
    }

    override fun writeAbsoluteText(path: String, text: String, overwrite: Boolean): WorkspaceFileEntry {
        val result = manager.executeRootfsCommand(
            root = root,
            command = "mkdir -p -- \"$(dirname -- ${path.shellQuote()})\" && " +
                (if (overwrite) "cat > ${path.shellQuote()}" else "set -C; cat > ${path.shellQuote()}"),
            cwd = "",
            directory = directory,
            overtimeMillis = 30_000,
            stdin = text.toByteArray(Charsets.UTF_8),
        )
        check(result.exitCode == 0) { result.stderr.ifBlank { "Unable to write $path" } }
        val file = manager.rootfsFile(root, path, directory)
        return WorkspaceFileEntry(path, file.name, file.isDirectory, file.length(), file.lastModified())
    }

    override fun localFile(area: WorkspaceStorageArea, path: String): File? =
        runCatching {
            if (area == WorkspaceStorageArea.FILES) manager.resolveFile(root, path, directory)
            else manager.rootfsFile(root, "/${path.trimStart('/')}", directory)
        }.getOrNull()

    override fun localAbsoluteFile(path: String): File? =
        runCatching { manager.rootfsFile(root, path, directory) }.getOrNull()

    override fun executeCommand(command: String, cwd: String, timeoutMillis: Long, stdin: ByteArray?) =
        manager.executeRootfsCommand(
            root = root,
            command = command,
            cwd = cwd,
            directory = directory,
            overtimeMillis = timeoutMillis,
            stdin = stdin,
            toolchain = toolchain,
        )

    override fun startBackgroundCommand(command: String, cwd: String, id: String) =
        manager.startRootfsBackgroundCommand(root, command, cwd, id, directory, toolchain)
}
