package me.rerere.rikkahub.ui.pages.extensions.skills

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.files.FileUtils
import me.rerere.rikkahub.data.skills.InvalidSkillDir
import me.rerere.rikkahub.data.skills.SkillFrontmatterParser
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.data.skills.SkillValidationException
import me.rerere.rikkahub.data.skills.SkillValidator
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.LinkedHashMap
import java.util.zip.ZipInputStream
import kotlin.collections.iterator

/** 从 GitHub 解析出来、等待用户挑选的技能。文件内容先放内存，确认后再写盘。 */
data class SkillImportCandidate(
    val name: String,
    val description: String,
    val files: Map<String, ByteArray>,
    val alreadyInstalled: Boolean,
)

class SkillsVM(
    private val context: Application,
    private val skillManager: SkillManager,
) : ViewModel() {
    private val _skills = MutableStateFlow<List<SkillMetadata>>(emptyList())
    val skills = _skills.asStateFlow()

    private val _invalidSkillDirs = MutableStateFlow<List<InvalidSkillDir>>(emptyList())
    val invalidSkillDirs = _invalidSkillDirs.asStateFlow()

    init {
        loadSkills()
    }

    private fun loadSkills() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshSkills()
        }
    }

    private fun refreshSkills() {
        _skills.value = skillManager.listSkills()
        _invalidSkillDirs.value = skillManager.listInvalidSkillDirs()
    }

    fun deleteInvalidSkillDir(dirName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            skillManager.deleteInvalidSkillDir(dirName)
            refreshSkills()
        }
    }

    fun saveSkill(name: String, content: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = skillManager.saveSkill(name, content)
            refreshSkills()
            withContext(Dispatchers.Main) {
                onResult(result != null)
            }
        }
    }

    fun deleteSkill(skill: SkillMetadata) {
        viewModelScope.launch(Dispatchers.IO) {
            skillManager.deleteSkill(skill)
            refreshSkills()
        }
    }

    fun importSkillFromFile(uri: Uri, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val fileName = FileUtils.getFileNameFromUri(context, uri).orEmpty()
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: run {
                        withContext(Dispatchers.Main) {
                            onResult(false, context.getString(R.string.skills_page_import_error_read_file))
                        }
                        return@launch
                    }

                val importedNames = if (isZipFile(fileName, bytes)) {
                    importSkillsFromZip(bytes)
                } else {
                    importSkillMarkdown(bytes)
                }

                refreshSkills()
                withContext(Dispatchers.Main) {
                    onResult(true, importedNames.joinToString())
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(
                        false,
                        e.message ?: context.getString(R.string.skills_page_unknown_error)
                    )
                }
            }
        }
    }

    companion object {
        /** 一次导入最多处理的技能数；GitHub 上的技能合集可能非常多，避免一次卡太久。 */
        private const val MAX_SKILLS_PER_IMPORT = 100
        private const val MAX_FILES_PER_SKILL = 2000
        private const val MAX_FILE_BYTES = 10 * 1024 * 1024
    }

    /**
     * 只下载并解析 GitHub 仓库里的技能，不直接安装。
     *
     * 多个技能时由预览页让用户挑选，单个技能由调用方直接安装。
     */
    fun previewSkillsFromGitHub(
        repoUrl: String,
        onResult: (List<SkillImportCandidate>?, String?) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val info = parseGitHubUrl(repoUrl) ?: run {
                    withContext(
                        Dispatchers.Main
                    ) { onResult(null, context.getString(R.string.skills_page_import_error_invalid_github_url)) }
                    return@launch
                }

                // 先用 Git Trees API 一次拿到整棵树；被截断或失败时退回逐目录的 Contents API
                val tree = runCatching { fetchRepoTree(info) }.getOrNull()
                val candidates = if (tree != null) {
                    previewSkillsFromTree(info, tree)
                } else {
                    previewSkillFromContents(info)
                }

                withContext(Dispatchers.Main) { onResult(candidates, null) }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    onResult(
                        null,
                        e.message ?: context.getString(R.string.skills_page_unknown_error)
                    )
                }
            }
        }
    }

    /** 安装用户在预览页选中的技能 */
    fun installSkills(
        candidates: List<SkillImportCandidate>,
        selectedNames: Set<String>,
        onResult: (List<String>) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val imported = candidates
                .filter { it.name in selectedNames }
                .mapNotNull { candidate ->
                    candidate.name.takeIf {
                        skillManager.saveSkillFileBytesAtomically(candidate.name, candidate.files)
                    }
                }
            refreshSkills()
            withContext(Dispatchers.Main) { onResult(imported.distinct()) }
        }
    }

    private data class GitHubTreeFile(val path: String)

    /**
     * GitHub Trees API：`/git/trees/{ref}?recursive=1`，一次请求列出整个仓库。
     * 返回 null 表示树被截断或响应异常，调用方应回退到 Contents API。
     */
    private fun fetchRepoTree(info: GitHubRepoInfo): List<GitHubTreeFile>? {
        val ref = URLEncoder.encode(info.branch, "UTF-8").replace("+", "%20")
        val apiUrl = "https://api.github.com/repos/${info.owner}/${info.repo}/git/trees/$ref?recursive=1"
        val json = downloadBytes(apiUrl)?.toString(Charsets.UTF_8) ?: return null
        val obj = JSONObject(json)
        if (obj.optBoolean("truncated", false)) return null
        val array = obj.optJSONArray("tree") ?: return null
        val files = ArrayList<GitHubTreeFile>(array.length())
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            if (item.optString("type") != "blob") continue
            val path = item.optString("path").takeIf { it.isNotBlank() } ?: continue
            files += GitHubTreeFile(path)
        }
        return files
    }

    /** 从整棵树里找出所有 `SKILL.md`，每个父目录是一个技能，文件用 raw 下载（不耗 API 配额）。 */
    private fun previewSkillsFromTree(info: GitHubRepoInfo, tree: List<GitHubTreeFile>): List<SkillImportCandidate> {
        val scopePrefix = info.path.trim('/')
        val skillMdPaths = tree
            .map { it.path }
            .filter { it == "SKILL.md" || it.endsWith("/SKILL.md") }
            .filter { scopePrefix.isEmpty() || it == "$scopePrefix/SKILL.md" || it.startsWith("$scopePrefix/") }
            .sorted()
        if (skillMdPaths.isEmpty()) {
            error(context.getString(R.string.skills_page_import_error_no_skill_md))
        }

        val basePaths = skillMdPaths.map { it.substringBeforeLast('/', missingDelimiterValue = "") }.distinct()
        val installedNames = skillManager.listSkills().mapTo(HashSet()) { it.name }
        val candidates = LinkedHashMap<String, SkillImportCandidate>()
        for (basePath in basePaths.take(MAX_SKILLS_PER_IMPORT)) {
            // 一个技能目录里可能还嵌套了另一个技能，外层技能不包含内层技能的文件
            val nestedBases = basePaths.filter { other ->
                other != basePath && (basePath.isEmpty() || other.startsWith("$basePath/"))
            }
            val skillFilesInTree = tree
                .filter { file ->
                    relativeToBase(file.path, basePath) != null &&
                        nestedBases.none { nested ->
                            file.path.startsWith("$nested/") || file.path == "$nested/SKILL.md"
                        }
                }
                .take(MAX_FILES_PER_SKILL)
            val skillMdFile = skillFilesInTree.firstOrNull {
                relativeToBase(it.path, basePath)?.equals("SKILL.md", ignoreCase = true) == true
            } ?: continue

            val skillMdBytes = downloadRaw(info, skillMdFile.path) ?: continue
            val skillMdContent = skillMdBytes.toString(Charsets.UTF_8)
            // 合集里可能有格式不完整的技能，跳过而不是让整次导入失败
            val name = SkillValidator.validate(skillMdContent).getOrNull() ?: continue
            if (name in candidates) continue

            val skillFiles = LinkedHashMap<String, ByteArray>()
            var complete = true
            for (file in skillFilesInTree) {
                val relativePath = relativeToBase(file.path, basePath) ?: continue
                val targetPath = if (relativePath.equals("SKILL.md", ignoreCase = true)) "SKILL.md" else relativePath
                val bytes = if (file.path == skillMdFile.path) {
                    skillMdBytes
                } else {
                    downloadRaw(info, file.path) ?: run {
                        complete = false
                        null
                    }
                } ?: continue
                if (bytes.size > MAX_FILE_BYTES) {
                    complete = false
                    continue
                }
                skillFiles[targetPath] = bytes
            }
            if (!complete || skillFiles.isEmpty()) continue
            candidates[name] = SkillImportCandidate(
                name = name,
                description = SkillFrontmatterParser.parse(skillMdContent)["description"].orEmpty(),
                files = skillFiles,
                alreadyInstalled = name in installedNames,
            )
        }

        if (candidates.isEmpty()) {
            error(context.getString(R.string.skills_page_import_error_no_valid_skill))
        }
        return candidates.values.toList()
    }

    /** 兼容路径：树接口不可用时逐目录列文件，只处理根目录的 SKILL.md。 */
    private fun previewSkillFromContents(info: GitHubRepoInfo): List<SkillImportCandidate> {
        // Collect all files recursively via GitHub Contents API
        val files = mutableListOf<Pair<String, String>>() // relativePath -> downloadUrl
        val listed = listFilesRecursively(info.owner, info.repo, info.branch, info.path, info.path, files)
        if (!listed) {
            error(context.getString(R.string.skills_page_import_error_github_list_failed))
        }

        val skillMdEntry = files.find { it.first == "SKILL.md" }
            ?: error(context.getString(R.string.skills_page_import_error_no_skill_md))

        val skillMdBytes = downloadBytes(skillMdEntry.second)
            ?: error(context.getString(R.string.skills_page_import_error_download_skill_md))

        val skillMdContent = skillMdBytes.toString(Charsets.UTF_8)
        val name = SkillValidator.validate(skillMdContent).getOrElse {
            error(invalidFormatMessage("SKILL.md", it))
        }

        // 按字节下载，避免图片等二进制附属文件被当作 UTF-8 文本解码而损坏
        val fileContents = LinkedHashMap<String, ByteArray>()
        for ((relativePath, downloadUrl) in files) {
            val content = if (relativePath == "SKILL.md") {
                skillMdBytes
            } else {
                downloadBytes(downloadUrl)
                    ?: error(context.getString(R.string.skills_page_import_error_download_file, relativePath))
            }
            fileContents[relativePath] = content
        }

        return listOf(
            SkillImportCandidate(
                name = name,
                description = SkillFrontmatterParser.parse(skillMdContent)["description"].orEmpty(),
                files = fileContents,
                alreadyInstalled = skillManager.findSkill(name) != null,
            )
        )
    }

    private fun relativeToBase(path: String, basePath: String): String? {
        if (basePath.isEmpty()) return path
        if (path == basePath) return null
        return path.removePrefix("$basePath/").takeIf { it != path }
    }

    private fun downloadRaw(info: GitHubRepoInfo, path: String): ByteArray? {
        val encodedPath = path.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val url = "https://raw.githubusercontent.com/${info.owner}/${info.repo}/${info.branch}/$encodedPath"
        return downloadBytes(url)
    }

    private fun invalidFormatMessage(path: String, error: Throwable): String {
        val reason = (error as? SkillValidationException)?.error
            ?.let { context.getString(it.messageRes, *it.formatArgs) }
            ?: error.message.orEmpty()
        return context.getString(R.string.skills_page_import_error_invalid_format, path, reason)
    }

    private fun importSkillMarkdown(bytes: ByteArray): List<String> {
        val content = bytes.toString(Charsets.UTF_8)
        val name = SkillValidator.validate(content).getOrElse { error(invalidFormatMessage("SKILL.md", it)) }
        val saved = skillManager.saveSkill(name, content) ?: error(context.getString(R.string.skills_page_save_failed))
        return listOf(saved.name)
    }

    private fun importSkillsFromZip(bytes: ByteArray): List<String> {
        val files = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zipInput ->
            while (true) {
                val entry = zipInput.nextEntry ?: break
                try {
                    if (!entry.isDirectory) {
                        val path = normalizeZipEntryPath(entry.name)
                        if (path != null) {
                            files[path] = zipInput.readBytes()
                        }
                    }
                } finally {
                    zipInput.closeEntry()
                }
            }
        }

        val skillMdPaths = files.keys
            .filter { it.substringAfterLast('/').equals("SKILL.md", ignoreCase = true) }
            .sorted()
        if (skillMdPaths.isEmpty()) {
            error(context.getString(R.string.skills_page_import_error_zip_no_skill_md))
        }
        val skillBasePaths = skillMdPaths.map {
            it.substringBeforeLast('/', missingDelimiterValue = "")
        }

        val importedNames = mutableListOf<String>()
        for (skillMdPath in skillMdPaths) {
            val skillContent = files[skillMdPath]?.toString(Charsets.UTF_8)
                ?: error(context.getString(R.string.skills_page_import_error_read_entry, skillMdPath))
            val name = SkillValidator.validate(skillContent).getOrElse { error(invalidFormatMessage(skillMdPath, it)) }

            val basePath = skillMdPath.substringBeforeLast('/', missingDelimiterValue = "")
            val skillFiles = LinkedHashMap<String, ByteArray>()
            for ((path, content) in files) {
                if (isInsideNestedSkill(path, basePath, skillBasePaths)) continue
                val relativePath = relativeToSkillBase(path, basePath) ?: continue
                val targetPath = if (relativePath.equals("SKILL.md", ignoreCase = true)) {
                    "SKILL.md"
                } else {
                    relativePath
                }
                skillFiles[targetPath] = content
            }

            val saved = skillManager.saveSkillFileBytesAtomically(name, skillFiles)
            if (!saved) {
                error(context.getString(R.string.skills_page_import_error_save_failed, name))
            }
            importedNames += name
        }
        return importedNames.distinct()
    }

    private fun isInsideNestedSkill(path: String, basePath: String, skillBasePaths: List<String>): Boolean {
        return skillBasePaths.any { otherBasePath ->
            otherBasePath != basePath &&
                isPathInsideBase(path, otherBasePath) &&
                (basePath.isBlank() || isPathInsideBase(otherBasePath, basePath))
        }
    }

    private fun isPathInsideBase(path: String, basePath: String): Boolean {
        return basePath.isBlank() || path == basePath || path.startsWith("$basePath/")
    }

    private fun relativeToSkillBase(path: String, basePath: String): String? {
        if (basePath.isBlank()) return path
        if (path == basePath) return null
        return path.removePrefix("$basePath/").takeIf { it != path }
    }

    private fun normalizeZipEntryPath(path: String): String? {
        val parts = path.replace('\\', '/')
            .trimStart('/')
            .split('/')
            .filter { it.isNotBlank() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun isZipFile(fileName: String, bytes: ByteArray): Boolean {
        return fileName.endsWith(".zip", ignoreCase = true) ||
            bytes.startsWithBytes(0x50, 0x4B, 0x03, 0x04) ||
            bytes.startsWithBytes(0x50, 0x4B, 0x05, 0x06) ||
            bytes.startsWithBytes(0x50, 0x4B, 0x07, 0x08)
    }

    private fun ByteArray.startsWithBytes(vararg values: Int): Boolean {
        if (size < values.size) return false
        return values.indices.all { index -> (this[index].toInt() and 0xFF) == values[index] }
    }

    private fun listFilesRecursively(
        owner: String,
        repo: String,
        branch: String,
        dirPath: String,
        basePath: String,
        result: MutableList<Pair<String, String>>,
    ): Boolean {
        val apiUrl = "https://api.github.com/repos/$owner/$repo/contents/$dirPath?ref=$branch"
        val json = downloadBytes(apiUrl)?.toString(Charsets.UTF_8) ?: return false
        val array = JSONArray(json)
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val type = item.getString("type")
            val itemPath = item.getString("path")
            val relativePath = itemPath.removePrefix("$basePath/").removePrefix(basePath)
            when (type) {
                "file" -> {
                    val downloadUrl = item.optString("download_url").takeIf { it.isNotBlank() }
                        ?: return false
                    result.add(relativePath to downloadUrl)
                }

                "dir" -> {
                    val ok = listFilesRecursively(owner, repo, branch, itemPath, basePath, result)
                    if (!ok) return false
                }
            }
        }
        return true
    }

    private fun parseGitHubUrl(url: String): GitHubRepoInfo? = parseGitHubRepoUrl(url)

    private fun downloadBytes(url: String): ByteArray? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        return try {
            val code = connection.responseCode
            // 未登录的 GitHub API 每小时仅 60 次，超限时给出明确提示而不是笼统的"读取失败"
            if ((code == 403 || code == 429) && connection.getHeaderField("X-RateLimit-Remaining") == "0") {
                error(context.getString(R.string.skills_page_import_error_github_rate_limit))
            }
            if (code == 200) connection.inputStream.use { it.readBytes() } else null
        } finally {
            connection.disconnect()
        }
    }
}

/** GitHub 地址解析结果；[path] 是仓库内的子目录（已去掉 `.git`、`blob`/`tree` 段与文件名） */
internal data class GitHubRepoInfo(
    val owner: String,
    val repo: String,
    val branch: String,
    val path: String,
)

/**
 * 解析用户粘贴的 GitHub 地址，支持：
 * - `https://github.com/owner/repo`
 * - `https://github.com/owner/repo/tree/<branch>/<sub/path>`
 * - `https://github.com/owner/repo/blob/<branch>/<sub/path>/SKILL.md`（文件地址，取所在目录）
 * - 结尾带 `.git`
 *
 * 解析不出来返回 null。抽成顶层函数以便单测，不依赖 ViewModel。
 */
internal fun parseGitHubRepoUrl(url: String): GitHubRepoInfo? {
    val trimmed = url.trim()
        .substringBefore('#')
        .substringBefore('?')
        .trimEnd('/')
        .removeSuffix(".git")
        // （在 removeSuffix 之后再 trimEnd，处理 ...git/ 这类地址）
        .trimEnd('/')
    val regex = Regex("""https?://(?:www\.)?github\.com/([^/]+)/([^/]+)(?:/(?:tree|blob)/([^/]+))?(/.*)?""")
    val match = regex.matchEntire(trimmed) ?: return null
    val owner = match.groupValues[1].takeIf { it.isNotBlank() } ?: return null
    val repo = match.groupValues[2].takeIf { it.isNotBlank() } ?: return null
    val branch = match.groupValues[3].ifBlank { "HEAD" }
    var subPath = match.groupValues[4].trimStart('/')
    // blob 地址指向单个文件（如 SKILL.md），技能导入要以它所在的目录为范围
    if (subPath.endsWith("/SKILL.md", ignoreCase = true) || subPath.equals("SKILL.md", ignoreCase = true)) {
        subPath = subPath.substringBeforeLast('/', missingDelimiterValue = "")
    }
    return GitHubRepoInfo(owner = owner, repo = repo, branch = branch, path = subPath)
}
