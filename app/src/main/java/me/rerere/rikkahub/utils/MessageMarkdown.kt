package me.rerere.rikkahub.utils

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.encodeBase64

/**
 * 把一条消息渲染成 Markdown 文本。
 *
 * 导出（[me.rerere.rikkahub.ui.pages.chat] 的 Markdown 导出）与「复制消息」共用这一个函数，
 * 保证剪贴板内容和导出文件里看到的一致——包括工具调用的名称、Call ID、输入 JSON 和输出。
 *
 * 曾经复制走的是 [UIMessage.toText]，它只拼 [UIMessagePart.Text]，工具调用会被静默丢掉，
 * 于是「导出里有工具调用、复制出来没有」。
 *
 * @param includeReasoning 是否包含模型推理；导出默认包含，复制跟随同一个默认值
 */
fun UIMessage.toMarkdown(
    includeReasoning: Boolean = true,
): String = buildString {
    parts.forEach { part ->
        when (part) {
            is UIMessagePart.Text -> {
                append(stripInternalPathLinks(part.text))
                appendLine()
            }

            is UIMessagePart.Image -> {
                append("![Image](${part.encodeBase64().getOrNull()?.base64})")
                appendLine()
            }

            is UIMessagePart.Reasoning -> {
                if (!includeReasoning) return@forEach
                part.reasoning.lines()
                    .filter { it.isNotBlank() }
                    .forEach {
                        append("> $it")
                        appendLine()
                    }
                appendLine()
            }

            is UIMessagePart.Tool -> {
                append("**Tool**: `${part.toolName}`")
                appendLine()
                if (part.toolCallId.isNotBlank()) {
                    append("- Call ID: `${part.toolCallId}`")
                    appendLine()
                }

                append("Input:")
                appendLine()
                append("```json")
                appendLine()
                append(JsonInstantPretty.encodeToString(part.inputAsJson()))
                appendLine()
                append("```")
                appendLine()

                if (part.output.isNotEmpty()) {
                    append("Output:")
                    appendLine()
                    part.output.forEach { outputPart ->
                        when (outputPart) {
                            is UIMessagePart.Text -> {
                                append("```text")
                                appendLine()
                                append(stripInternalPathLinks(outputPart.text))
                                appendLine()
                                append("```")
                                appendLine()
                            }

                            is UIMessagePart.Reasoning -> {
                                outputPart.reasoning.lines()
                                    .filter { it.isNotBlank() }
                                    .forEach {
                                        append("> $it")
                                        appendLine()
                                    }
                            }

                            is UIMessagePart.Image -> {
                                append("![Tool Image](${outputPart.encodeBase64().getOrNull()?.base64})")
                                appendLine()
                            }

                            is UIMessagePart.Document -> {
                                append("[Document: ${outputPart.fileName}](${outputPart.url})")
                                appendLine()
                            }

                            is UIMessagePart.Video -> {
                                append("[Video](${outputPart.url})")
                                appendLine()
                            }

                            is UIMessagePart.Audio -> {
                                append("[Audio](${outputPart.url})")
                                appendLine()
                            }

                            else -> {}
                        }
                    }
                }
                appendLine()
            }

            is UIMessagePart.Steer -> {
                // 插话是用户在中途说的话，按用户内容渲染
                appendLine("> **Interjection**")
                part.parts.forEach { inner ->
                    when (inner) {
                        is UIMessagePart.Text -> {
                            append(stripInternalPathLinks(inner.text))
                            appendLine()
                        }

                        is UIMessagePart.Image -> {
                            append("![Image](${inner.encodeBase64().getOrNull()?.base64})")
                            appendLine()
                        }

                        is UIMessagePart.Document -> {
                            append("[Document: ${inner.fileName}](${inner.url})")
                            appendLine()
                        }

                        is UIMessagePart.Video -> {
                            append("[Video](${inner.url})")
                            appendLine()
                        }

                        is UIMessagePart.Audio -> {
                            append("[Audio](${inner.url})")
                            appendLine()
                        }

                        else -> {}
                    }
                }
            }

            else -> {}
        }
    }
}
