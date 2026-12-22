package com.catsmoker.app.screens.gaming.mode

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which recorded kernel nodes deactivation writes back, and which it must leave alone. */
class KernelNodeRestoreTest {

    @Test
    fun `a node still holding its prior is skipped`() {
        assertEquals(
            KernelNodeRestore.Action.SKIP_UNCHANGED,
            KernelNodeRestore.decide(current = "1209600", prior = "1209600", rootAvailable = true)
        )
        // Trailing whitespace from sysfs reads is not a change.
        assertEquals(
            KernelNodeRestore.Action.SKIP_UNCHANGED,
            KernelNodeRestore.decide(current = "1209600\n", prior = "1209600", rootAvailable = false)
        )
    }

    @Test
    fun `without root a value the phone moved itself is not treated as our leftover`() {
        // POCO X3 NFC, Shizuku only: policy6/scaling_max_freq was 1209600 at capture and 2304000
        // when Gaming Mode was turned off. Every kernel-node apply path is root-gated, so this
        // session never wrote it.
        assertEquals(
            KernelNodeRestore.Action.SKIP_NOT_OURS,
            KernelNodeRestore.decide(current = "2304000", prior = "1209600", rootAvailable = false)
        )
        // An unreadable node with no root is skipped the same way, never reported as refused.
        assertEquals(
            KernelNodeRestore.Action.SKIP_NOT_OURS,
            KernelNodeRestore.decide(current = null, prior = "1209600", rootAvailable = false)
        )
    }

    @Test
    fun `with root a differing node is written back and verified`() {
        assertEquals(
            KernelNodeRestore.Action.WRITE,
            KernelNodeRestore.decide(current = "2304000", prior = "1209600", rootAvailable = true)
        )
        assertEquals(
            KernelNodeRestore.Action.WRITE,
            KernelNodeRestore.decide(current = null, prior = "1209600", rootAvailable = true)
        )
    }
}
