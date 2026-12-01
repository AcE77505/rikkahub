package me.rerere.workspace

import java.io.File
import java.io.InputStream
import java.io.OutputStream

class HostWorkspaceBackend(
    private val manager: WorkspaceManager,
    private val root: String,
    private val directory: String? = null,
    private val toolchain: ToolchainEnvironment? = null,
) : WorkspaceBackend {
    override val layout = WorkspaceLayout(
        workspaceDir = manager.targetDir(root, directory).absolutePath,
        writableRoots = listOf(manager.targetDir(root, directory).absolutePath),
    )

    override fun shell(): String = HostShellRunner.shellPath

    override fun listFiles(area: WorkspaceStorageArea, path: String) =
        manager.listFiles(root, path, if (area == WorkspaceStorageArea.LINUX) null else directory)

    override fun readText(path: String) = manager.readText(root, path, directory)

    override fun writeText(path: String, text: String, overwrite: Boolean) =
        manager.writeText(root, path, text, directory, overwrite)

    override fun importFile(
        area: WorkspaceStorageArea,
        destinationPath: String,
        fileName: String,
        inputStream: InputStream,
    ) = manager.importFile(root, destinationPath, fileName, inputStream, directory)

    override fun fileSize(area: WorkspaceStorageArea, path: String) = manager.fileSize(root, path, directory)

    override fun exportFile(area: WorkspaceStorageArea, path: String, outputStream: OutputStream) =
        manager.exportFile(root, path, outputStream, directory)

    override fun deleteFile(area: WorkspaceStorageArea, path: String, recursive: Boolean) =
        manager.deleteFile(root, path, recursive, directory)

    override fun absoluteFileSize(path: String): Long = fileSize(WorkspaceStorageArea.FILES, path)

    override fun exportAbsoluteFile(path: String, outputStream: OutputStream) =
        exportFile(WorkspaceStorageArea.FILES, path, outputStream)

    override fun writeAbsoluteText(path: String, text: String, overwrite: Boolean) =
        writeText(path, text, overwrite)

    override fun localFile(area: WorkspaceStorageArea, path: String): File? =
        runCatching { manager.resolveFile(root, path, directory) }.getOrNull()

    override fun localAbsoluteFile(path: String): File? =
        runCatching { manager.resolveFile(root, path, directory) }.getOrNull()

    override fun executeCommand(command: String, cwd: String, timeoutMillis: Long, stdin: ByteArray?) =
        manager.executeCommand(
            root = root,
            command = command,
            cwd = cwd,
            directory = directory,
            overtimeMillis = timeoutMillis,
            stdin = stdin,
            toolchain = toolchain,
        )

    override fun startBackgroundCommand(command: String, cwd: String, id: String) =
        manager.startBackgroundCommand(root, command, cwd, directory, toolchain, id)
}
