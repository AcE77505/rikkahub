package me.rerere.ai.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorParserTest {
    @Test
    fun `error message gets the http code appended`() {
        val error = Json.parseToJsonElement("""{"error":{"message":"rate limited"}}""")
            .parseErrorDetail(429)

        assertEquals("rate limited (HTTP 429)", error.message)
        assertEquals(429, error.httpCode)
    }

    @Test
    fun `bare text error body also gets the http code`() {
        // 网关返回的错误体可能只有一句纯文本
        val error = Json.parseToJsonElement("\"Bad Gateway\"").parseErrorDetail(502)

        assertEquals("Bad Gateway (HTTP 502)", error.message)
    }

    @Test
    fun `error body without a status field keeps the whole object`() {
        val error = buildJsonObject { put("type", "invalid_request") }
            .parseErrorDetail(400)

        assertEquals("""{"type":"invalid_request"} (HTTP 400)""", error.message)
    }

    @Test
    fun `code already present in the message is not appended twice`() {
        val error = Json.parseToJsonElement("""{"message":"Failed to get response: 502 Bad Gateway"}""")
            .parseErrorDetail(502)

        assertEquals("Failed to get response: 502 Bad Gateway", error.message)
    }

    @Test
    fun `stream error events without a response have no code`() {
        val error = Json.parseToJsonElement("""{"error":{"message":"overloaded"}}""")
            .parseErrorDetail()

        assertEquals("overloaded", error.message)
        assertEquals(null, error.httpCode)
    }

    @Test
    fun `html error page keeps the status code instead of losing it`() {
        // Cloudflare 524 返回的是 HTML 错误页，不能因为不是 JSON 就把状态码丢掉
        val html = """
            <!DOCTYPE html><html><head><title>example.com | 524: A timeout occurred</title></head>
            <body><h1>A timeout occurred</h1></body></html>
        """.trimIndent()

        val error = html.toHttpException(524)

        assertEquals(524, error?.httpCode)
        // 文案里带状态码，重试判定才能识别；HTML 标签不应原样进界面
        assertTrue(error!!.message!!.contains("524"))
        assertFalse(error.message!!.contains("<"))
        assertTrue(error.message!!.contains("A timeout occurred"))
    }

    @Test
    fun `json body still goes through the structured parser`() {
        val error = """{"error":{"message":"rate limited"}}""".toHttpException(429)

        assertEquals("rate limited (HTTP 429)", error?.message)
        assertEquals(429, error?.httpCode)
    }

    @Test
    fun `empty body yields null so the original exception is kept`() {
        // 连接层失败时响应体为空，必须返回 null 让调用方保留可重试的 IOException
        assertEquals(null, "".toHttpException(524))
        assertEquals(null, (null as String?).toHttpException(524))
    }
}
