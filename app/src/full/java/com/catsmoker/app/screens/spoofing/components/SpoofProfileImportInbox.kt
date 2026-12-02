package com.catsmoker.app.screens.spoofing.components
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * One-shot inbox for profiles received via Android SHARE/VIEW intents.
 *
 * MainActivity parses the incoming content into [pending] (never a Uri — the
 * granting process may die before the user opens the Profiles screen); the Profiles
 * list takes it once and clears it. Plain in-memory state on purpose: a reboot
 * discards a pending import rather than importing it twice.
 */
object SpoofProfileImportInbox {
    private val result = MutableStateFlow<SpoofProfileSharing.ImportResult?>(null)
    val pending = result.asStateFlow()

    fun offer(importResult: SpoofProfileSharing.ImportResult) {
        result.value = importResult
    }

    /** Returns and clears the pending import, or null when there is none. */
    fun take(): SpoofProfileSharing.ImportResult? = result.getAndUpdate { null }
}
