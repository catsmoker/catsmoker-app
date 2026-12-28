package com.catsmoker.app.telemetry

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricsOwnerLeaseTest {

    @Test
    fun firstOwnerStartsAndOnlyLastReleaseStops() {
        val lease = MetricsOwnerLease()
        assertTrue(lease.acquire("home"))
        assertFalse(lease.acquire("overlay"))
        assertFalse(lease.acquire("home"))
        assertFalse(lease.release("home"))
        assertTrue(lease.release("overlay"))
    }

    @Test
    fun releasingUnknownOwnerWhenEmptyReportsEmpty() {
        val lease = MetricsOwnerLease()
        assertTrue(lease.release("nobody"))
    }

    @Test
    fun reacquiringAfterEveryoneLeftStartsAgain() {
        val lease = MetricsOwnerLease()
        assertTrue(lease.acquire("home"))
        assertTrue(lease.release("home"))
        assertTrue(lease.acquire("overlay"))
        assertTrue(lease.release("overlay"))
    }
}
