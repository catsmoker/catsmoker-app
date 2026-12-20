package com.catsmoker.app.features.editgamefiles.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The codec-preference write used to report success when the hidden binder method did not exist
 * on the device at all: `method?.invoke(...) ; return true`. Every one of those paths is a silent
 * "applied" the codec card then confirmed against nothing.
 */
class FileServiceCodecPolicyTest {

    @Test
    fun missingBinderMethodIsNotSuccess() {
        var invoked = false
        val accepted = issueCodecPreference(methodFound = false) { invoked = true }
        assertFalse(accepted)
        // And the call must not be attempted at all when the method was never resolved.
        assertFalse(invoked)
    }

    @Test
    fun presentMethodThatReturnsIsSuccess() {
        var invoked = false
        val accepted = issueCodecPreference(methodFound = true) { invoked = true }
        assertTrue(accepted)
        assertTrue(invoked)
    }

    @Test
    fun binderExceptionIsARefusalNotASuccess() {
        val accepted = issueCodecPreference(methodFound = true) {
            throw SecurityException("BLUETOOTH_PRIVILEGED missing")
        }
        assertFalse(accepted)
    }

    @Test
    fun invocationTargetExceptionIsAlsoARefusal() {
        val accepted = issueCodecPreference(methodFound = true) {
            throw java.lang.reflect.InvocationTargetException(IllegalStateException("refused"))
        }
        assertFalse(accepted)
    }
}
