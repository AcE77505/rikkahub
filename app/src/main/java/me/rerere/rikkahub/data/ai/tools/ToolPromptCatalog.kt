package me.rerere.rikkahub.data.ai.tools

import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.data.ai.tools.local.LOCATION_TOOL_NAME
import me.rerere.rikkahub.data.ai.tools.local.SYSTEM_INTENT_TOOL_NAME

/**
 * 「设置 → 工具提示词」里可编辑的工具分类。
 *
 * 只列出确实会向模型发送 description / system prompt 的内置工具；MCP 工具的描述由服务端提供，
 * 子代理工具的描述会动态列出当前可用的子代理，因此都不在这里开放。
 */
internal enum class ToolPromptCategory {
    SKILLS,
    MEMORY,
    SEARCH,
    CONVERSATION,
    LOCAL_TOOLS,
    WORKSPACE_TOOLS,
    DYNAMIC_TOOLS,
    ASSISTANT_CONFIG,
}

internal data class ToolPromptEntry(
    val name: String,
    val category: ToolPromptCategory,
    val label: String = name,
    val defaultDescription: String,
    val defaultSystemPrompt: String = "",
)

private fun desc(text: String): String = text.trimIndent().replace("\n", " ")

private fun prompt(text: String): String = text.trimIndent()

/**
 * `search_tools` 的默认说明文字。
 *
 * 运行时（[DynamicToolEntries]）与「设置 → 工具提示词」共用这一份，避免两边文案漂移：
 * 设置页里看到并编辑的默认值，就是真正发给模型的那段话。
 */
internal val DEFAULT_SEARCH_TOOLS_DESCRIPTION: String = """
    Discover additional tools that are not listed in this session.
    Use this when:
    - the user names a tool, or the task needs a capability, that is not in your tool list
    - the user asks for something that the current tools cannot do
    - the task involves files, shell commands, external services, or MCP
    - the request is vague and you need to know what is available before answering
    Pass the exact tool name when the user named one; otherwise pass short keywords.
    Results must be invoked through call_tool.
    Only if a call to an MCP tool actually fails because its server cannot be connected, tell the user it
    cannot be connected and suggest refreshing that server in Settings → MCP. Do not claim a server is
    unreachable before you have tried to call it.
""".trimIndent()

/**
 * `search_tools` 的默认系统提示，同样由运行时与设置页共用。
 *
 * 核心是场景「模型遇到不在工具列表里的工具」：不当作能力缺失，而是先按名字检索再调用——
 * 这正是动态工具存在的意义。
 */
internal val DEFAULT_SEARCH_TOOLS_SYSTEM_PROMPT: String = """
    **Dynamic tools**
    Some tools are not sent with every request because their definitions are large. They are still
    available: call `search_tools` with a few keywords (or an exact tool name) to get a definition,
    then call `call_tool` with `calls=[{"tool_name": "...", "params": "{...}"}]` to run it.

    - A tool you were not given is not a missing capability: it is most likely in the dynamic tool
      index. If the user names a tool, or the task needs one you do not have, call `search_tools`
      with that exact name first, then `call_tool` with the result.
    - Never call a tool that is not in your tool list directly; search for it first.
    - Never tell the user a capability is unavailable before searching.
    - Only report a tool as unavailable after `search_tools` returns no match or `call_tool` actually fails.
    - When the user's request is vague, search before asking questions: the right tool may already exist.
    - Batch independent calls in one `call_tool` request; wait for results before calls that depend on them.
    - Search results carry a status. A server marked not connected will connect on first call. A server
      marked unavailable may still recover (for example after the user refreshes it in Settings → MCP),
      so try the call once before concluding anything. Only report a server as unreachable after a real
      call to it fails; never say so based on the status alone.
    - Only after a call to an MCP tool actually fails because its server cannot be connected, tell the user
      it cannot be connected and suggest opening Settings → MCP to refresh that server. Do not claim a server
      is unreachable before you have tried to call it.
""".trimIndent()

internal const val OBSCURA_CLI_PROMPT_KEY = "obscura_cli"

/**
 * 不在工具列表里注册 obscura，只在系统提示里声明这个 CLI；模型通过工作区 shell 自己拼命令。
 * 截图只能写成文件，不能作为图片内容返回，因此提示词里明确说明这一点。
 */
internal val DEFAULT_OBSCURA_CLI_PROMPT = """
    **Built-in browser CLI (obscura)**
    A real headless browser is available as the `obscura` command inside the workspace shell. Use it for
    JavaScript-rendered pages, a specific URL the user provided, or a screenshot. Use search_web/scrape_web
    for discovery; do not guess URLs.
    - Readable page content: `obscura fetch <url> --dump markdown --timeout 30 --quiet`
    - Other output: `--dump text|html|links|assets|cookies|original`
    - Evaluate JavaScript: `obscura fetch <url> --eval 'document.title' --quiet` (wrap multi-statement code in an IIFE)
    - Wait for content: `--selector '#main'`; `--wait-until load|domcontentloaded|networkidle0`
    - Screenshot: `obscura fetch <url> -s shot.png --quiet`. This writes a PNG file. To look at it, call `read_file`
      with the same path (absolute paths are safest; relative paths resolve against the workspace root, not the shell's
      current directory). Image files come back as image content, so this works when the model supports images.
    - Network: loopback and LAN addresses are blocked by default; use `--allow-private-network` only when the
      user explicitly asks for a local page.
    - Large pages: pipe through `head -c 20000` or narrow the page with a selector.
    - One invocation handles one page; there is no persistent session, clicking, or login.
""".trimIndent()


internal val TOOL_PROMPT_ENTRIES: List<ToolPromptEntry> = listOf(
    // 技能
    ToolPromptEntry(
        SKILL_VIEW_TOOL_NAME,
        ToolPromptCategory.SKILLS,
        defaultDescription = """
            Load and apply a skill to get specialized instructions or capabilities.
            Call this tool when the user's request matches one of the available skills.
            Pass `path` to read a supporting file (text is returned as text, images as image content).
        """.let(::desc),
        defaultSystemPrompt = prompt(
            """
            **Skills**
            You have access to the following skills. Use the `view_skill` tool to load a skill's instructions when the user's request matches.
            - Call `view_skill` with `name` to read `SKILL.md`. Pass `path` to read a file referenced by the skill; text files come back as text, image files (png/jpeg/webp/gif) come back as image content so you can look at them directly when the model supports images.
            - Only use paths that appear in the `SKILL.md` content or in the skill's file list. Do not guess or infer paths.
            - To run a skill's scripts or work with binary files, call `export_skill` to copy the skill into the local workspace (or the app sandbox when no local workspace is declared), then use the local shell and file tools on the exported files.
            <available_skills> is appended at runtime; saving an override replaces this whole prompt, including that list.
            """
        ),
    ),
    ToolPromptEntry(
        "export_skill",
        ToolPromptCategory.SKILLS,
        defaultDescription = """
            Copy a skill's files into the local workspace (or the app sandbox when no local workspace is declared) so you can run its scripts or process binary files.
            Defaults to exporting the whole skill to `skills/<skill-name>/`; pass `path` to export only one file or subdirectory, and `destination` to choose another directory inside that workspace.
        """.let(::desc),
    ),

    // 记忆
    ToolPromptEntry(
        "memory_read",
        ToolPromptCategory.MEMORY,
        defaultDescription = "Read one or more memory files. Returns each file's content and version.".let(::desc),
    ),
    ToolPromptEntry(
        "memory_write",
        ToolPromptCategory.MEMORY,
        defaultDescription = """
            Create a memory file or overwrite it entirely. content is the complete file; lines not included are removed.
            if_version: pass "new" for a new file, or the version returned by the most recent read or write of an existing file.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "memory_str_replace",
        ToolPromptCategory.MEMORY,
        defaultDescription = """
            Replace the single occurrence of old_str in a memory file with new_str. An empty new_str deletes it.
            Rejected when old_str matches zero or several places.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "memory_append",
        ToolPromptCategory.MEMORY,
        defaultDescription = "Append one line to the end of a memory file.".let(::desc),
    ),
    ToolPromptEntry(
        "memory_delete",
        ToolPromptCategory.MEMORY,
        defaultDescription = "Delete an entire memory file. Only use when the user explicitly asks to forget a whole topic.".let(::desc),
    ),
    ToolPromptEntry(
        "memory_list",
        ToolPromptCategory.MEMORY,
        defaultDescription = "List memory files (path, size, update time), optionally filtered by path prefix.".let(::desc),
    ),
    ToolPromptEntry(
        MemoryToolNames.SEARCH,
        ToolPromptCategory.MEMORY,
        defaultDescription = """
            Search the memory library for a keyword. Returns matching files with a short snippet around each match,
            so you can locate what the user stored before reading the full file.
        """.let(::desc),
    ),
    ToolPromptEntry(
        MemoryToolNames.EXPORT,
        ToolPromptCategory.MEMORY,
        defaultDescription = """
            Export one or more memory files to a file or directory. Relative destination paths resolve against the
            workspace directory. Existing destination files are not overwritten unless overwrite is true.
        """.let(::desc),
    ),
    ToolPromptEntry(
        MemoryToolNames.IMPORT,
        ToolPromptCategory.MEMORY,
        defaultDescription = """
            Import .md files from a file or directory into the memory library. Relative source paths resolve against
            the workspace directory. The whole import is rejected if any target memory path already exists;
            existing memory files are never overwritten.
        """.let(::desc),
    ),

    // 搜索
    ToolPromptEntry(
        "search_web",
        ToolPromptCategory.SEARCH,
        defaultDescription = """
            Search the web for up-to-date or specific information.
            Use this when the user asks for the latest news, current facts, or needs verification.
            Do not treat result order as proof of freshness. Prefer primary sources and inspect
            each result's title, URL, publication date, and content before making a current claim.
            Use the optional publication-date and domain filters only when they match the question.
            If a date or primary source is missing, or sources conflict, run another focused search
            or use scrape_web to verify the most relevant source before answering.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "scrape_web",
        ToolPromptCategory.SEARCH,
        defaultDescription = """
            Scrape a URL for detailed page content.
            Use this when the user requests content from a specific page, when search snippets are insufficient,
            or when a current claim needs verification against a specific source.
            Avoid using it for common questions unless the user asks.
        """.let(::desc),
    ),

    // 对话检索
    ToolPromptEntry(
        "recent_chats",
        ToolPromptCategory.CONVERSATION,
        defaultDescription = """
            List the user's recent conversations with you to understand their preferences and ongoing topics.
            Returns conversation titles and the date of last activity, ordered by pinned first then most recently updated.
            Use this when you need quick context about what the user has been discussing lately.
            Only titles and dates are returned; use `conversation_search` to look up the actual content.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "conversation_search",
        ToolPromptCategory.CONVERSATION,
        defaultDescription = """
            Full-text search across the user's past conversations to recall specific information they mentioned before.
            Use focused keywords. Run multiple searches with different keywords if needed.
            Each result includes the conversation title, a snippet with matched keywords wrapped in [brackets], and the date.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "conversation_read",
        ToolPromptCategory.CONVERSATION,
        defaultDescription = """
            Read the messages of one conversation in full, by position.
            Use it when a message you were given was cut off, or a search snippet needs its surrounding context.
            Positions are the #numbers shown next to each message.
        """.let(::desc),
    ),

    // 本地工具
    ToolPromptEntry(
        OBSCURA_CLI_PROMPT_KEY,
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = "Declare the built-in obscura headless-browser CLI for the workspace shell.".let(::desc),
        defaultSystemPrompt = DEFAULT_OBSCURA_CLI_PROMPT,
    ),
    ToolPromptEntry(
        "get_time_info",
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = """
            Get the current local date and time info from the device.
            Returns year/month/day, weekday, ISO date/time strings, timezone, and timestamp.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "clipboard_tool",
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = """
            Read or write plain text from the device clipboard.
            Use action: read or write. For write, provide text.
            Do NOT write to the clipboard unless the user has explicitly requested it.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "text_to_speech",
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = """
            Speak text aloud to the user using the device's text-to-speech engine.
            Use this when the user asks you to read something aloud, or when audio output is appropriate.
            The tool returns immediately; audio plays in the background on the device.
            Provide natural, readable text without markdown formatting.
        """.let(::desc),
        // 默认 system prompt 由当前 TTS provider 的语气引导决定，这里是空的
    ),
    ToolPromptEntry(
        "get_screen_time",
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = """
            Get the user's app screen usage (screen time) over a time range.
            Specify a custom interval with 'begin'/'end', or use the 'range' preset (today/week).
            Returns the total foreground time and a per-app breakdown sorted by usage time (descending).
            The device timezone is '{timezone}'; times without an explicit offset are interpreted in this timezone.
            Requires the 'Usage access' special permission; if it is not granted, the device's usage
            access settings page is opened automatically and an error is returned.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "calendar_query",
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = """
            Query calendar events on the user's device within a time range.
            Specify a custom interval with 'begin'/'end', or use the 'range' preset (today/week/month).
            Returns a list of events with title, description, location, start/end times, and calendar info.
            The device timezone is '{timezone}'; times without an explicit offset are interpreted in this timezone.
            Requires the 'Calendar' permission; if it is not granted, an error is returned and the
            permission request is triggered automatically.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "calendar_create",
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = """
            Create a new calendar event on the user's device.
            Requires title and start time at minimum. End time defaults to 1 hour after start.
            The device timezone is '{timezone}'; times without an explicit offset are interpreted in this timezone.
            Requires the 'Calendar' permission; if it is not granted, an error is returned and the
            permission request is triggered automatically.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "chart_display",
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = """
            Display a line, bar, or scatter chart to the user inside the chat.
            For line and bar charts, every series must use 'values' (numbers aligned by position with x_axis.data)
            and must not use 'points'. For scatter charts, every series must use 'points' ({x, y} numbers)
            and must not use 'values'.
            Bar charts always start from 0, so axis 'min'/'max' are not allowed for bar charts.
            For line and bar charts the X axis is categorical: x_axis only supports 'title' and 'data',
            so x_axis 'min'/'max' and log scale are not allowed; use y_axis for range and log scale.
            Axis 'data' labels are only allowed on x_axis for line and bar charts.
            The chart is rendered for the user directly; you don't need to repeat the raw data in your reply.
        """.let(::desc),
    ),
    ToolPromptEntry(
        SYSTEM_INTENT_TOOL_NAME,
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = """
            Hand a task to the system app that can handle it. This only opens that app; it does not finish
            the task, and the result does not prove the task was completed.
            kinds and their fields:
            alarm(hour, minute, message?, days?) - days are 1=Monday..7=Sunday, omit for a one-shot alarm;
            timer(seconds, message?);
            dial(number) - opens the dialer with the number filled in, never places the call;
            sms_draft(text, number?) - opens the messaging app with the text, never sends it;
            share(text, app?) - opens the system share sheet, or the target app when 'app' is given;
            navigate(destination or lat+lng, mode?, map?) - opens a map app with the route, never starts navigation.
            Prefer this over describing steps for the user to follow. After calling, tell the user what to
            confirm in the opened screen instead of assuming it is done.
        """.let(::desc),
    ),
    ToolPromptEntry(
        LOCATION_TOOL_NAME,
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = """
            Read the device's current location. Returns the position in three coordinate systems:
            wgs84 (the system's raw value), gcj02 (Amap, Tencent, most Chinese maps) and bd09 (Baidu Maps).
            In mainland China they differ by several hundred meters, so use the pair that matches the map
            you are about to hand the coordinates to.
            Also returns accuracy and, when the provider supplies them, altitude, bearing and speed.
            Requires the location permission; if it is not granted, an error is returned and the permission
            request is triggered from the settings page.
            Set prefer_fresh to false to accept a cached position immediately instead of waiting for a fix.
            The result is raw coordinates, not a place name: look up or describe the place yourself.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "ask_user",
        ToolPromptCategory.LOCAL_TOOLS,
        defaultDescription = """
            Ask the user one or more questions when you need clarification, additional information, or confirmation.
            Each question can optionally provide a list of suggested options for the user to choose from.
            The user may provide a free-text answer for every question, including single and multi selection questions.
            For multi selection questions, custom text can be combined with selected options.
            The answers will be returned as a JSON object mapping question IDs to the user's responses.
        """.let(::desc),
    ),

    // 工作区工具（{workspace_root} 在运行时替换为实际目录）
    ToolPromptEntry(
        "read_file",
        ToolPromptCategory.WORKSPACE_TOOLS,
        defaultDescription = """
            Read a file. Relative paths resolve against {workspace_root}.
            Absolute paths are allowed, so the skills, uploads and built-in skills folders can be read directly.
            Supports UTF-8 text files and image files (png, jpg, jpeg, gif, webp, bmp, svg, heic, heif, avif, ico).
            Files above the configured read limit (Settings > Tools) are not returned in full: they are either
            reported by size only or truncated to their beginning. Use the shell tool (head/tail/sed) to read the rest.
            The current limit and overflow behavior are appended to this description at runtime.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "write_file",
        ToolPromptCategory.WORKSPACE_TOOLS,
        defaultDescription = """
            Write a UTF-8 text file. Relative paths resolve against {workspace_root}.
            Parent directories are created as needed. Files outside the workspace directory require user approval.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "edit_file",
        ToolPromptCategory.WORKSPACE_TOOLS,
        defaultDescription = """
            Edit a UTF-8 text file. Relative paths resolve against {workspace_root}.
            Provide old_text and new_text. By default old_text must occur exactly once; set replace_all=true to replace every occurrence.
            If no exact match is found, whitespace-tolerant line matching is attempted automatically.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "shell",
        ToolPromptCategory.WORKSPACE_TOOLS,
        defaultDescription = """
            Run a shell command in the workspace or sandbox. Use cwd for a path relative to that directory.
            The command runs in the local Android shell (or the remote Linux shell for an SSH workspace).
            After starting a background task, do not stay on it: keep working or reply, and rely on the
            completion notice instead of waiting for it.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "shell_output",
        ToolPromptCategory.WORKSPACE_TOOLS,
        defaultDescription = """
            Read the output of a background command started by shell with run_in_background.
            Returns output written since the previous call, plus the exit code once it has finished.
            You are notified automatically when a background command finishes, so do not stay on a
            background task: do not repeatedly poll it and do not wait on it just to watch progress.
            Only use this when you genuinely need its output before then, such as checking that a
            server started.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "shell_kill",
        ToolPromptCategory.WORKSPACE_TOOLS,
        defaultDescription = """
            Stop a background command started by shell with run_in_background.
            The process and its descendants are terminated; output written so far stays in the log file.
        """.let(::desc),
    ),

    // 修改其他助手的工具
    ToolPromptEntry(
        "list_assistants",
        ToolPromptCategory.ASSISTANT_CONFIG,
        defaultDescription = """
            List all assistants on this device except the one used by the current conversation.
            Returns each assistant's id, name, effective system prompt preview, and preset dialogue group summaries.
            Use the returned id with get_assistant or update_assistant.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "get_assistant",
        ToolPromptCategory.ASSISTANT_CONFIG,
        defaultDescription = """
            Read one assistant's editable configuration: name, effective system prompt, system prompt presets,
            preset dialogue groups, and generation settings. Resolve the target by id (preferred) or exact name.
            This tool is read-only.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "update_assistant",
        ToolPromptCategory.ASSISTANT_CONFIG,
        defaultDescription = """
            Update another assistant's configuration. Resolve the target by id (preferred) or exact name.
            The current conversation's assistant cannot be modified. Scalar fields are optional.
            system_prompt_presets and preset_message_groups are upserts by id/title, not replacements.
            Use replace_* to clear a list and delete_* to remove items. Long prompts can be passed
            as an absolute local file path via system_prompt_file, prompt_file, or messages_file.
        """.let(::desc),
        defaultSystemPrompt = """
            Only when the user asks, use update_assistant to manage other assistants; never modify the current assistant, and call list_assistants or get_assistant first.
            Array fields are upserts by id/title, not replacements. Send at most one long preset or dialogue group per call; for large text pass system_prompt_file, prompt_file, or messages_file instead of inlining it. Use replace_* only when you intentionally want to clear a list.
        """.let(::prompt),
    ),
    ToolPromptEntry(
        "list_assistant_memories",
        ToolPromptCategory.ASSISTANT_CONFIG,
        defaultDescription = """
            List another assistant's memory files. Returns path, title, description, version and update time.
            Use the returned path with read_assistant_memory, write_assistant_memory or delete_assistant_memory.
            The current conversation's assistant cannot be accessed.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "read_assistant_memory",
        ToolPromptCategory.ASSISTANT_CONFIG,
        defaultDescription = """
            Read one or more memory files of another assistant. Returns each file's content and version.
            Pass at most 20 paths per call, e.g. ["/topics/food.md"].
        """.let(::desc),
    ),
    ToolPromptEntry(
        "write_assistant_memory",
        ToolPromptCategory.ASSISTANT_CONFIG,
        defaultDescription = """
            Create or overwrite a memory file of another assistant. content is the complete file.
            Instead of inlining long content, pass content_file with an absolute path readable by the app;
            the file is read as UTF-8 (max 1 MiB) and used only when content is absent.
            if_version: "new" for a new file, or the version returned by the latest read/write; omit to allow upsert.
            Memory files are limited to 48 KiB each.
        """.let(::desc),
    ),
    ToolPromptEntry(
        "delete_assistant_memory",
        ToolPromptCategory.ASSISTANT_CONFIG,
        defaultDescription = "Delete one memory file of another assistant. Pass if_version to avoid deleting a file that changed.".let(::desc),
    ),
    ToolPromptEntry(
        "import_assistant_memory",
        ToolPromptCategory.ASSISTANT_CONFIG,
        defaultDescription = """
            Import memory files from a local path into another assistant's memory library.
            source is an absolute path to a single .md file or a directory (scanned up to 3 levels, at most 200 files).
            For a single file, path overrides the target path (default /<file name>.md).
            For a directory, files keep their relative paths.
            overwrite=false (default) skips files that already exist; overwrite=true replaces them.
            Each file is limited to 48 KiB.
        """.let(::desc),
    ),

    // 动态工具：两个入口工具本身由客户端实现，这里只开放它们的说明文字
    ToolPromptEntry(
        "search_tools",
        ToolPromptCategory.DYNAMIC_TOOLS,
        defaultDescription = DEFAULT_SEARCH_TOOLS_DESCRIPTION.let(::desc),
        defaultSystemPrompt = DEFAULT_SEARCH_TOOLS_SYSTEM_PROMPT,
    ),
    ToolPromptEntry(
        "call_tool",
        ToolPromptCategory.DYNAMIC_TOOLS,
        defaultDescription = """
            Invoke one or more tools found by search_tools.
            Each call uses the exact tool name and a JSON-encoded object string of arguments.
            Use "{}" for no arguments. Calls keep individual approval and results; execution is not atomic.
            If a call actually fails because its MCP server cannot be connected, tell the user it cannot be connected
            and suggest opening Settings → MCP to refresh that server. Only mention this after a real failure; never
            claim a server is unreachable before trying it.
        """.let(::desc),
    ),
)
    // 不带 obscura 的编译版本不在「工具提示词」里显示这个条目
    .filterNot { !BuildConfig.INCLUDE_OBSCURA && it.name == OBSCURA_CLI_PROMPT_KEY }
