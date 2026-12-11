package me.rerere.rikkahub.utils

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「复制消息」与「导出 Markdown」共用 [UIMessage.toMarkdown]。
 *
 * 这里锁住两件事：工具调用必须出现在文本里（曾经复制走 `toText()`，工具调用被静默丢掉），
 * 以及推理是否包含由参数控制。
 */
class MessageMarkdownTest {
    private fun message(vararg parts: UIMessagePart) = UIMessage(role = MessageRole.ASSISTANT, parts = parts.toList())

    @Test
    fun toolCallIsIncludedWithInputAndOutput() {
        val text = message(
            UIMessagePart.Text("先看下目录"),
            UIMessagePart.Tool(
                toolCallId = "call_123",
                toolName = "shell",
                input = """{"command":"ls"}""",
                output = listOf(UIMessagePart.Text("a.txt")),
            ),
        ).toMarkdown()

        // 正文
        assertTrue(text.contains("先看下目录"))
        // 工具名与 Call ID
        assertTrue(text.contains("**Tool**: `shell`"))
        assertTrue(text.contains("- Call ID: `call_123`"))
        // 输入 JSON（prettyPrint 后是多行，逐键断言）
        assertTrue(text.contains("\"command\""))
        assertTrue(text.contains("ls"))
        // 输出
        assertTrue(text.contains("Output:"))
        assertTrue(text.contains("a.txt"))
    }

    @Test
    fun pendingToolWithoutOutputOmitsOutputSection() {
        val text = message(
            UIMessagePart.Tool(toolCallId = "c1", toolName = "read_file", input = """{"path":"x"}"""),
        ).toMarkdown()

        assertTrue(text.contains("**Tool**: `read_file`"))
        assertFalse(text.contains("Output:"))
    }

    @Test
    fun reasoningIsIncludedByDefaultAndCanBeExcluded() {
        val parts = arrayOf(
            UIMessagePart.Reasoning(reasoning = "思考中"),
            UIMessagePart.Text("答案"),
        )

        assertTrue(message(*parts).toMarkdown().contains("> 思考中"))
        assertFalse(message(*parts).toMarkdown(includeReasoning = false).contains("思考中"))
    }

    @Test
    fun plainTextMessageIsUnchanged() {
        assertEquals("你好\n", message(UIMessagePart.Text("你好")).toMarkdown())
    }
}
