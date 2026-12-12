package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.ProviderSetting
import me.rerere.asr.ASRProviderSetting
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_OCR_PROMPT
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_SUGGESTION_PROMPT
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_TITLE_PROMPT
import me.rerere.rikkahub.data.ai.prompts.DEFAULT_TRANSLATION_PROMPT
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.ai.transformers.DEFAULT_WORKSPACE_PROMPT
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.QuickMessage
import me.rerere.rikkahub.data.model.SubAgent
import me.rerere.rikkahub.data.model.SubAgentToolDefaults
import me.rerere.rikkahub.data.model.Tag
import me.rerere.rikkahub.data.sync.s3.S3Config
import me.rerere.rikkahub.ui.components.ui.ToolNameDisplay
import me.rerere.rikkahub.ui.theme.CustomTheme
import me.rerere.rikkahub.ui.theme.PresetThemes
import me.rerere.search.SearchCommonOptions
import me.rerere.search.SearchServiceOptions
import me.rerere.tts.provider.TTSProviderSetting
import kotlin.uuid.Uuid

/** 命令超时提示阈值的默认值（秒） */
const val DEFAULT_SHELL_OVERTIME_SECONDS = 30

/** `read_file` 单个文件的上限默认值（字节）：128 KiB */
const val DEFAULT_READ_FILE_LIMIT_BYTES = 128 * 1024

/** `read_file` 文件大小上限的可选档位（字节）；-1 表示不限制 */
val READ_FILE_LIMIT_BYTES_OPTIONS: List<Long> = listOf(
    128L * 1024,
    256L * 1024,
    512L * 1024,
    1024L * 1024,
    -1L,
)

/** 文件超过上限时的处理方式 */
@Serializable
enum class ReadFileOverflowBehavior {
    /** 不读取内容，只回报这是大文件及其大小 */
    REPORT_ONLY,

    /** 发送前 N 字节的内容，并注明已截断 */
    TRUNCATE,
}

/**
 * 默认开启的本地工具。
 *
 * 时间与询问用户是无副作用的读/问能力，图表显示只影响渲染，读取文件是其余工作区工具的前置；
 * 写/编辑/执行命令会改动设备或文件，仍然默认关闭。
 */
val DEFAULT_LOCAL_TOOLS: List<LocalToolOption> = listOf(
    LocalToolOption.TimeInfo,
    LocalToolOption.AskUser,
    LocalToolOption.ChartDisplay,
    LocalToolOption.WorkspaceReadFile,
)

@Serializable
data class Settings(
    @Transient
    val init: Boolean = false,
    val dynamicColor: Boolean = true,
    val themeId: String = PresetThemes[0].id,
    val customThemes: List<CustomTheme> = emptyList(),
    val developerMode: Boolean = false,
    val displaySetting: DisplaySetting = DisplaySetting(),
    val networkSetting: NetworkSetting = NetworkSetting(),
    val favoriteModels: List<Uuid> = emptyList(),
    val chatModelId: Uuid = Uuid.random(),
    val fastModelId: Uuid = Uuid.random(),
    val fastModelReasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
    // 记忆整理用的模型，没设置时用快速模型
    val memoryModelId: Uuid? = null,
    val memoryModelReasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
    val imageGenerationModelId: Uuid = Uuid.random(),
    val enableAutoTitle: Boolean = true,
    val titlePrompt: String = DEFAULT_TITLE_PROMPT,
    val translateModeId: Uuid = Uuid.random(),
    val translatePrompt: String = DEFAULT_TRANSLATION_PROMPT,
    val translateThinkingBudget: Int = 0,
    // 翻译页的目标语言，存 BCP 47 语言标签
    val translateTargetLanguage: String = "zh-CN",
    val enableSuggestion: Boolean = true,
    val suggestionPrompt: String = DEFAULT_SUGGESTION_PROMPT,
    // 回复结束后上下文占用达到聊天模型上下文窗口的 autoCompressThreshold 时自动压缩历史
    val enableAutoCompress: Boolean = true,
    val autoCompressThreshold: Float = 0.8f,
    val ocrModelId: Uuid = Uuid.random(),
    val ocrPrompt: String = DEFAULT_OCR_PROMPT,
    val assistantId: Uuid = DEFAULT_ASSISTANT_ID,
    val providers: List<ProviderSetting> = DEFAULT_PROVIDERS,
    val assistants: List<Assistant> = DEFAULT_ASSISTANTS,
    val assistantTags: List<Tag> = emptyList(),
    val searchServices: List<SearchServiceOptions> = listOf(SearchServiceOptions.DEFAULT),
    val searchCommonOptions: SearchCommonOptions = SearchCommonOptions(),
    val searchServiceSelected: Int = 0,
    val mcpServers: List<McpServerConfig> = emptyList(),
    val webDavConfig: WebDavConfig = WebDavConfig(),
    val s3Config: S3Config = S3Config(),
    // RemoteFileStore 上传临时素材用的桶，和备份的 s3Config 互不影响；items 字段在这里不使用
    val uploadS3Config: S3Config = S3Config(),
    val mediaGenerationProviders: List<MediaGenerationProviderSetting> = emptyList(),
    val ttsProviders: List<TTSProviderSetting> = DEFAULT_TTS_PROVIDERS,
    val selectedTTSProviderId: Uuid = DEFAULT_SYSTEM_TTS_ID,
    val defaultTTSPlaybackSpeed: Float = 1.0f,
    val asrProviders: List<ASRProviderSetting> = emptyList(),
    val selectedASRProviderId: Uuid? = null,
    val modeInjections: List<PromptInjection.ModeInjection> = DEFAULT_MODE_INJECTIONS,
    val lorebooks: List<Lorebook> = emptyList(),
    val quickMessages: List<QuickMessage> = emptyList(),
    // 全局工具开关（含 4 个工作区工具），所有助手共用；不再按助手绑定工作区
    // 默认开启几项日常最常用的能力：时间、询问用户、图表与工作区读取
    val localTools: List<LocalToolOption> = DEFAULT_LOCAL_TOOLS,
    // 工具设置项里工具标识符的展示方式；默认长按查看，避免干扰标题和描述
    val toolNameDisplay: ToolNameDisplay = ToolNameDisplay.LONG_PRESS,
    // 工具审批的用户覆盖项（toolName -> needsApproval），未覆盖的工具沿用 WorkspaceToolDefaultApprovals
    val toolApprovals: Map<String, Boolean> = emptyMap(),
    // 工具提示词覆盖（工具名 -> 文本）；没列出的工具使用内置默认
    val toolDescriptionOverrides: Map<String, String> = emptyMap(),
    val toolSystemPromptOverrides: Map<String, String> = emptyMap(),
    // 动态工具：开启后体积超过阈值的工具不再随请求发送，模型按需用 search_tools 检索
    val dynamicToolsEnabled: Boolean = false,
    // 始终常驻的工具名通配符（支持 * 与 ?）
    val dynamicToolsAlwaysLoaded: List<String> = emptyList(),
    // 子代理定义，全局共享；哪个助手能派发哪些由 Assistant.enabledSubAgents 决定
    val subAgents: List<SubAgent> = emptyList(),
    // 未自定义 allowedTools 的子代理共享这一份默认工具模板
    val subAgentDefaultTools: Set<String> = SubAgentToolDefaults.DEFAULT_ALLOWED_TOOLS,
    // 全局子代理模型；null 表示跟随父轮模型
    val subAgentModelId: Uuid? = null,
    // 每个会话同时运行的子代理上限
    val subAgentMaxConcurrency: Int = 3,
    // 命令超时提示阈值（秒），null 表示无限制：既不提示也不自动停止
    val shellOvertimeSeconds: Int? = DEFAULT_SHELL_OVERTIME_SECONDS,
    // read_file 可读的单个文件上限（字节）；-1 表示不限制
    val readFileLimitBytes: Long = DEFAULT_READ_FILE_LIMIT_BYTES.toLong(),
    // 文件超过上限时怎么处理：只回报大小，或截断后发送前 N 字节
    val readFileOverflowBehavior: ReadFileOverflowBehavior = ReadFileOverflowBehavior.REPORT_ONLY,
    // 超过阈值后是否自动停止命令；关闭时只提示、命令继续执行
    val shellAutoStopOnOvertime: Boolean = false,
    // 允许 AI 把长命令放到后台运行
    val shellBackgroundEnabled: Boolean = true,
    // 每个会话同时运行的后台命令上限
    val shellBackgroundMaxRunning: Int = 5,
    // 后台命令结束/被用户停止时是否在对话里插入提示
    val shellBackgroundNotify: Boolean = true,
    // 工作区提示词模板；只在有工作区被声明时才会发出去
    val workspacePrompt: String = DEFAULT_WORKSPACE_PROMPT,
    val webServerEnabled: Boolean = false,
    val webServerPort: Int = 8080,
    val webServerJwtEnabled: Boolean = false,
    val webServerAccessPassword: String = "",
    val webServerLocalhostOnly: Boolean = false,
    val backupReminderConfig: BackupReminderConfig = BackupReminderConfig(),
    val sponsorAlertDismissedAt: Int = 0,
    // 点击消息里的文件路径时优先用哪个应用打开
    val pathOpenPreference: PathOpenPreference = PathOpenPreference.MT_MANAGER,
    // 两个 MT 管理器都装时用户选过的包名；为空表示还没选过
    val pathOpenMtPackage: String? = null,
) {
    companion object {
        // 构造一个用于初始化的settings, 但它不能用于保存，防止使用初始值存储
        fun dummy() = Settings(init = true)
    }
}

@Serializable
data class NetworkSetting(
    val userAgent: String = "",
    val proxyUrl: String = "",
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val enableAutoRetry: Boolean = true,
)

@Serializable
enum class ChatFontFamily {
    @SerialName("default")
    DEFAULT,

    @SerialName("serif")
    SERIF,

    @SerialName("monospace")
    MONOSPACE,

    @SerialName("custom")
    CUSTOM,
}

@Serializable
enum class BackgroundEffectType {
    @SerialName("blur")
    BLUR,

    @SerialName("glass")
    GLASS,
}

@Serializable
enum class ConversationSortOrder {
    @SerialName("update_time")
    UPDATE_TIME,

    @SerialName("create_time")
    CREATE_TIME,
}

@Serializable
data class DisplaySetting(
    val userAvatar: Avatar = Avatar.Dummy,
    val userNickname: String = "",
    val showUserAvatar: Boolean = true,
    val showAssistantBubble: Boolean = false,
    val splitAssistantBubbleByParagraph: Boolean = false,
    val bubbleOpacity: Float = 1.0f,
    val showModelIcon: Boolean = true,
    val showModelName: Boolean = true,
    val showDateTimeInMessage: Boolean = false,
    val showTokenUsage: Boolean = true,
    val showThinkingContent: Boolean = true,
    val autoCloseThinking: Boolean = true,
    val updateCheckDisabledUntilEpochMillis: Long = 0L,
    val showMessageJumper: Boolean = true,
    val messageJumperOnLeft: Boolean = false,
    val fontSizeRatio: Float = 1.0f,
    val enableMessageGenerationHapticEffect: Boolean = false,
    val skipCropImage: Boolean = true,
    val enableNotificationOnMessageGeneration: Boolean = false,
    val enableLiveUpdateNotification: Boolean = false,
    val enableFloatingChatWindow: Boolean = false,
    val codeBlockAutoWrap: Boolean = false,
    val codeBlockAutoCollapse: Boolean = false,
    val showLineNumbers: Boolean = false,
    val ttsOnlyReadQuoted: Boolean = false,
    val ttsOnlyReadOutsideBrackets: Boolean = false,
    val autoPlayTTSAfterGeneration: Boolean = false,
    val voiceModeListenWhileReplying: Boolean = true,
    val pasteLongTextAsFile: Boolean = false,
    val pasteLongTextThreshold: Int = 1000,
    val sendOnEnter: Boolean = false,
    val enableAutoScroll: Boolean = true,
    val enableLatexRendering: Boolean = true,
    val enableQuoteHighlight: Boolean = false,
    val enableBlurEffect: Boolean = false,
    val backgroundEffectType: BackgroundEffectType = BackgroundEffectType.BLUR,
    val chatFontFamily: ChatFontFamily = ChatFontFamily.DEFAULT,
    val chatCustomFontPath: String = "",
    val chatCustomFontName: String = "",
    val enableVolumeKeyScroll: Boolean = false,
    val volumeKeyScrollRatio: Float = 1.0f,
    // 在会话菜单里显示「请求前缀」入口；默认关闭，只有排查提示词的人才需要
    val showRequestPrefix: Boolean = false,
    val conversationSortOrder: ConversationSortOrder = ConversationSortOrder.UPDATE_TIME,
)

@Serializable
data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val path: String = "rikkahub_backups",
    val items: List<BackupItem> = DEFAULT_BACKUP_ITEMS,
)

@Serializable
data class BackupReminderConfig(
    val enabled: Boolean = false,
    val intervalDays: Int = 7,
    /** 任意渠道最近一次成功备份的时间，用于到期提醒 */
    val lastBackupTime: Long = 0L,
    /** WebDAV 渠道最近一次成功备份的时间，0 表示从未在该渠道备份 */
    val lastWebDavBackupTime: Long = 0L,
    /** S3 渠道最近一次成功备份的时间，0 表示从未在该渠道备份 */
    val lastS3BackupTime: Long = 0L,
)

/** 点击消息里的路径时优先用什么打开。 */
@Serializable
enum class PathOpenPreference {
    @SerialName("mt_manager")
    MT_MANAGER,

    @SerialName("system")
    SYSTEM,

    /** 每次点击都询问用哪个应用打开 */
    @SerialName("ask")
    ASK,
}
