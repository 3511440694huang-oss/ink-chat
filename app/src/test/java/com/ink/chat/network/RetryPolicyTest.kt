package com.ink.chat.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** M5.9：重试修正判定（半截内容不重试 / 超时最多重试 1 次）。纯 JVM。 */
class RetryPolicyTest {

    private val retryPlan = RetryPolicy.Plan(true, 1000L)
    private val noPlan = RetryPolicy.Plan(false, 0L)

    @Test
    fun normalRetryAllowed() {
        assertTrue(RetryPolicy.shouldRetry(retryPlan, hasContent = false, isTimeout = false, attempt = 1))
    }

    @Test
    fun contentBlocksRetry() {
        assertFalse(RetryPolicy.shouldRetry(retryPlan, hasContent = true, isTimeout = false, attempt = 1))
    }

    @Test
    fun timeoutRetriesOnceOnly() {
        assertTrue(RetryPolicy.shouldRetry(retryPlan, hasContent = false, isTimeout = true, attempt = 1))
        assertFalse(RetryPolicy.shouldRetry(retryPlan, hasContent = false, isTimeout = true, attempt = 2))
    }

    @Test
    fun planRejectsWhenNoRetry() {
        assertFalse(RetryPolicy.shouldRetry(noPlan, hasContent = false, isTimeout = false, attempt = 1))
    }

    @Test
    fun nonTimeoutHonorsPlan() {
        assertTrue(RetryPolicy.shouldRetry(retryPlan, hasContent = false, isTimeout = false, attempt = 2))
    }
}