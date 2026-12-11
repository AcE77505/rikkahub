package me.rerere.rikkahub.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.rerere.rikkahub.AppScope
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 更新提示的「关闭」状态。
 *
 * 曾经的 bug：关闭标记是 Compose 里的 `remember`，Activity 一重建（旋转、深色模式切换、
 * 分屏）或侧栏重新进入就重置，关掉的更新提示又冒出来。修法是把状态挪到进程级
 * （[UpdateChecker.dismissedVersions]），这里锁住它的读写语义。
 */
class UpdateCheckerDismissTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        // AppScope 绑 Dispatchers.Main，单测里需要先替换
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun checker() = UpdateChecker(
        client = OkHttpClient(),
        appScope = AppScope(),
    )

    @Test
    fun dismissedVersionStaysDismissed() = runTest(dispatcher) {
        val checker = checker()

        assertTrue(checker.dismissedVersions.value.isEmpty())

        checker.dismissVersion("3.5.0")

        assertTrue("3.5.0" in checker.dismissedVersions.value)
        // 再次读取仍然保持：状态不在 composition 里，Activity 重建也不会丢
        assertTrue("3.5.0" in checker.dismissedVersions.value)
    }

    @Test
    fun dismissingAnotherVersionKeepsTheFirstAndLeavesOthersAlone() = runTest(dispatcher) {
        val checker = checker()

        checker.dismissVersion("3.5.0")
        checker.dismissVersion("3.6.0")

        assertEquals(setOf("3.5.0", "3.6.0"), checker.dismissedVersions.value)
        // 关掉的只是这两个版本，更新的版本仍应提示
        assertFalse("3.7.0" in checker.dismissedVersions.value)
    }
}
