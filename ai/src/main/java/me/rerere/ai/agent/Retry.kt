package me.rerere.ai.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import me.rerere.ai.util.HttpException
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** 服务端临时故障的 HTTP 状态码：限流与网关/服务过载，通常过一会儿重试就能成功 */
private val RETRYABLE_CODES = setOf(429, 500, 502, 503, 504, 524)

private val RETRYABLE_STATUS = Regex("""\b(429|500|502|503|504|524)\b""")

/**
 * 判断一次失败是否值得重试。
 *
 * 除了网络层的 [IOException]（连不上、超时、读到一半断开），还认服务端返回的临时状态码：
 * provider 把非 2xx 直接抛成 `Exception("Failed to get response: 429 ...")`，
 * 这类限流 / 过载错误重试即可恢复，不能当作终态直接中断对话。
 *
 * provider 用 [HttpException.httpCode] 带上结构化状态码时优先按它判断：
 * Cloudflare 的 524 响应体是 HTML 错误页，解析后文案里可能一个数字都没有，
 * 只靠文本匹配会漏掉。
 */
internal fun isRetryableFailure(error: Throwable): Boolean {
    if (error is IOException) return true
    generateSequence(error) { it.cause }
        .filterIsInstance<HttpException>()
        .mapNotNull { it.httpCode }
        .firstOrNull { it in RETRYABLE_CODES }
        ?.let { return true }
    val message = generateSequence(error) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
    if (message.isBlank()) return false
    if (RETRYABLE_STATUS.containsMatchIn(message)) return true
    val lower = message.lowercase()
    // 流式请求的错误体经 parseErrorDetail() 解析后只剩文案，502 的数字会丢，这里按措辞兜底
    return "rate limit" in lower ||
        "too many requests" in lower ||
        "overloaded" in lower ||
        "service unavailable" in lower ||
        "temporarily unavailable" in lower ||
        "bad gateway" in lower ||
        "gateway time-out" in lower ||
        "gateway timeout" in lower ||
        // Cloudflare 524（源站处理超时）的 HTML 错误页标题
        "a timeout occurred" in lower
}

/**
 * 请求模型失败时的重试策略：最多重试 [maxRetries] 次，等待时间从 [initialDelay] 开始每次翻倍。
 *
 * 默认重试网络故障，以及 429/5xx 这类服务端临时错误（见 [isRetryableFailure]）。
 */
data class RetryPolicy(
    val maxRetries: Int,
    val initialDelay: Duration = 1.seconds,
    val retryOn: (Throwable) -> Boolean = ::isRetryableFailure,
) {
    companion object {
        val NONE = RetryPolicy(maxRetries = 0)

        /** 网络自动重试：最多 3 次，间隔 1s、2s、4s */
        val NETWORK = RetryPolicy(maxRetries = 3)
    }
}

/** 第 [retry] 次重试（共 [maxRetries] 次）将在 [delay] 后开始，[cause] 是上一次失败的原因 */
data class RetryAttempt(
    val cause: Throwable,
    val retry: Int,
    val maxRetries: Int,
    val delay: Duration,
)

/**
 * 按 [policy] 执行 [block]：失败且允许重试时先调用 [onRetry]，等待后再执行一次。
 */
suspend fun <T> withRetry(
    policy: RetryPolicy,
    onRetry: suspend (RetryAttempt) -> Unit = {},
    block: suspend () -> T,
): T {
    var retries = 0
    while (true) {
        try {
            return block()
        } catch (error: Throwable) {
            // 用户主动停止生成时，底层连接也可能以 IOException("canceled") 收尾；
            // 先检查协程状态，确保取消不会被当作网络波动重新拉起。
            currentCoroutineContext().ensureActive()
            if (error is CancellationException || retries >= policy.maxRetries || !policy.retryOn(error)) {
                throw error
            }
            retries++
            val backoff = policy.initialDelay * (1 shl (retries - 1))
            onRetry(RetryAttempt(error, retries, policy.maxRetries, backoff))
            delay(backoff)
        }
    }
}
