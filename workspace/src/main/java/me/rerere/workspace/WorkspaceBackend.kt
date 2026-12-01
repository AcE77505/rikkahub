package me.rerere.workspace

import java.io.File
import java.io.InputStream
import java.io.OutputStream

interface WorkspaceBackend {
    val layout: WorkspaceLayout

    fun shell(): String
    fun listFiles(area: WorkspaceStorageArea, path: String): List<WorkspaceFileEntry>
    fun readText(path: String): String
    fun writeText(path: String, text: String, overwrite: Boolean): WorkspaceFileEntry
    fun importFile(
        area: WorkspaceStorageArea,
        destinationPath: String,
        fileName: String,
        inputStream: InputStream,
    ): WorkspaceFileEntry
    fun fileSize(area: WorkspaceStorageArea, path: String): Long
    fun exportFile(area: WorkspaceStorageArea, path: String, outputStream: OutputStream)
    fun deleteFile(area: WorkspaceStorageArea, path: String, recursive: Boolean): Boolean
    fun absoluteFileSize(path: String): Long
    fun exportAbsoluteFile(path: String, outputStream: OutputStream)
    fun writeAbsoluteText(path: String, text: String, overwrite: Boolean): WorkspaceFileEntry
    fun localFile(area: WorkspaceStorageArea, path: String): File?
    fun localAbsoluteFile(path: String): File?
    fun executeCommand(
        command: String,
        cwd: String,
        timeoutMillis: Long,
        stdin: ByteArray?,
    ): WorkspaceCommandResult

    fun startBackgroundCommand(command: String, cwd: String, id: String): WorkspaceBackgroundCommand =
        throw UnsupportedOperationException("Background commands are not supported in this workspace")
}

data class WorkspaceLayout(
    val workspaceDir: String,
    val writableRoots: List<String>,
    val approvalRoots: List<String> = emptyList(),
) {
    fun absolutePath(area: WorkspaceStorageArea, path: String): String {
        val relative = path.trim('/')
        return when (area) {
            WorkspaceStorageArea.FILES -> if (relative.isEmpty()) workspaceDir else "$workspaceDir/$relative"
            WorkspaceStorageArea.LINUX -> "/$relative"
        }
    }

    fun relativeToWorkspace(path: String): String =
        path.removePrefix("$workspaceDir/").removePrefix(workspaceDir)

    fun isWritable(path: String): Boolean {
        val normalized = normalizeAbsolutePath(path) ?: return false
        fun List<String>.deepestMatch(): Int? = filter { root ->
            normalized == root || normalized.startsWith("$root/")
        }.maxOfOrNull { it.length }
        val writable = writableRoots.deepestMatch() ?: return false
        val approval = approvalRoots.deepestMatch() ?: return true
        return writable > approval
    }

    private fun normalizeAbsolutePath(path: String): String? {
        if (!path.startsWith("/")) return null
        val segments = ArrayDeque<String>()
        path.split('/').forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> segments.removeLastOrNull() ?: return null
                else -> segments.addLast(segment)
            }
        }
        return segments.joinToString(separator = "/", prefix = "/")
    }
}

data class WorkspaceBindMount(
    val source: File,
    val target: String,
    val writable: Boolean = false,
) {
    init {
        require(target.startsWith("/")) { "Bind mount target must be absolute: $target" }
    }
}

data class WorkspaceTerminalContext(
    val filesDir: File,
    val linuxDir: File,
    val tempDir: File,
    val bindMounts: List<WorkspaceBindMount> = emptyList(),
    val shellCompatibilityMode: Boolean = false,
    val extraEnv: Map<String, String> = emptyMap(),
    val pathPrepend: List<String> = emptyList(),
)

data class WorkspaceTerminalLaunch(
    val executable: String,
    val cwd: String,
    val args: List<String>,
    val env: List<String>,
)
