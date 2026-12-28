package com.catsmoker.app.application.appearance

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test

class LocaleHelperRestartTest {

    @Test
    fun wedgedTeardownReturnsWithinTheBound() {
        val release = CountDownLatch(1)
        val startedAt = System.nanoTime()
        try {
            LocaleHelper.runBoundedTeardown(100) {
                release.await(5, TimeUnit.SECONDS)
            }
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
            assertTrue("teardown wait was not bounded: ${elapsedMs}ms", elapsedMs < 1_500)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun teardownRunsBeforeReturningWhenItFinishesQuickly() {
        var ran = false
        LocaleHelper.runBoundedTeardown(1_000) { ran = true }
        assertTrue(ran)
    }
}
