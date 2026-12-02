package com.catsmoker.app.screens.permissions

import com.catsmoker.app.platform.permissions.AccessStatus

internal enum class GamingAccessStatus {
    NOT_GRANTED,
    ANDROID_REQUIRED,
    PENDING_SAVE,
    VERIFYING,
    DISCONNECTED,
    UNAVAILABLE,
    UNSUPPORTED,
    GRANTED;

    companion object {
        /** A checked draft does not grant access; installed apps only need saved consent. */
        fun of(
            selected: Boolean,
            confirmed: Boolean,
            android: AccessStatus = AccessStatus.GRANTED
        ): GamingAccessStatus {
            if (!selected) return NOT_GRANTED
            return when (android) {
                AccessStatus.DENIED -> ANDROID_REQUIRED
                AccessStatus.VERIFYING -> VERIFYING
                AccessStatus.DISCONNECTED -> DISCONNECTED
                AccessStatus.UNAVAILABLE -> UNAVAILABLE
                AccessStatus.UNSUPPORTED -> UNSUPPORTED
                AccessStatus.GRANTED -> if (confirmed) GRANTED else PENDING_SAVE
            }
        }
    }
}
