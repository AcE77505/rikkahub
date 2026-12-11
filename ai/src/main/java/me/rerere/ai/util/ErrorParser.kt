package me.rerere.ai.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

class HttpException(
    message: String,
    /** 失败响应的 HTTP 状态码；只有错误体里拿不到时（如流内 error 事件）才为 null */
    val httpCode: Int? = null,
) : RuntimeException(message)

/**
 * 把错误响应体解析成可读的异常。
 *
 * 错误体通常只有文案（`Bad Gateway`、`rate limited`），状态码单独由 [httpCode] 带上：
 * 界面显示的文案末尾会追加 `(HTTP 429)` 这样的提示，方便直接看出是限流还是网关故障。
 * 已经带过状态码的文案不会重复追加。
 */
fun JsonElement.parseErrorDetail(httpCode: Int? = null): HttpException {
    return when (this) {
        is JsonObject -> {
            // 尝试获取常见的错误字段
            val errorFields = listOf("error", "detail", "message", "description")

            // 查找第一个存在的错误字段
            val foundField = errorFields.firstOrNull { this[it] != null }

            if (foundField != null) {
                // 递归解析找到的字段值
                this[foundField]!!.parseErrorDetail(httpCode)
            } else {
                // 如果没有找到任何错误字段，序列化整个对象
                HttpException(Json.encodeToString(JsonElement.serializer(), this).withHttpCode(httpCode), httpCode)
            }
        }

        is JsonArray -> {
            if (this.isEmpty()) {
                HttpException("Unknown error: Empty JSON array", httpCode)
            } else {
                // 递归解析数组的第一个元素
                this.first().parseErrorDetail(httpCode)
            }
        }

        is JsonPrimitive -> {
            // 对于基本类型，直接使用其内容
            HttpException(this.jsonPrimitive.content.withHttpCode(httpCode), httpCode)
        }

        else -> {
            // 其他情况，序列化整个元素
            HttpException(Json.encodeToString(JsonElement.serializer(), this).withHttpCode(httpCode), httpCode)
        }
    }
}

/** 给错误文案补上状态码；文案里已经有同一个状态码时原样返回 */
private fun String.withHttpCode(httpCode: Int?): String {
    if (httpCode == null || isBlank()) return this
    if (Regex("""\b$httpCode\b""").containsMatchIn(this)) return this
    return "$this (HTTP $httpCode)"
}

/**
 * 把**非 JSON** 的响应体（最常见的是 Cloudflare 的 524 HTML 错误页）转成异常。
 *
 * 原来的流程是 `Json.parseToJsonElement(bodyRaw).parseErrorDetail(code)`，
 * 响应体不是 JSON 时解析就抛异常、落进 catch 分支，`response.code` 随之丢失，
 * 重试判定于是看不到 524。文案里带上状态码，[isRetryableFailure] 才能认出它。
 *
 * 只截取开头的可读文本，避免把整页 HTML 塞进界面和日志。
 */
fun rawErrorBody(raw: String?, httpCode: Int?): HttpException {
    val text = raw.orEmpty()
        .replace(Regex("""<[^>]*>"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .take(160)
    return HttpException(text.ifBlank { "HTTP $httpCode" }.withHttpCode(httpCode), httpCode)
}

/**
 * 把响应体解析成带状态码的 [HttpException]。
 *
 * 优先按 JSON 解析（保留 provider 原本的错误结构）；响应体不是 JSON 时退回 [rawErrorBody]，
 * 这样状态码不会因为「解析失败」而丢掉——Cloudflare 的 524 就是纯 HTML 错误页。
 *
 * 响应体为空时返回 null，由调用方保留自己原有的异常（通常是连接层的 `IOException`，
 * 它本身就可重试，不能被一个「没有状态码的新异常」覆盖掉）。
 */
fun String?.toHttpException(httpCode: Int?): HttpException? {
    if (isNullOrBlank()) return null
    return runCatching { Json.parseToJsonElement(this).parseErrorDetail(httpCode) }
        .getOrElse { rawErrorBody(this, httpCode) }
}
