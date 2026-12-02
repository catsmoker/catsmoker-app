package com.catsmoker.app.ui.components

import androidx.annotation.StringRes
import com.catsmoker.app.R
import com.catsmoker.app.platform.permissions.AccessStatus

@get:StringRes
internal val AccessStatus.labelRes: Int
    get() = when (this) {
        AccessStatus.VERIFYING -> R.string.onb_perm_verifying
        AccessStatus.GRANTED -> R.string.onb_perm_granted
        AccessStatus.DENIED -> R.string.onb_perm_not_granted
        AccessStatus.UNAVAILABLE -> R.string.onb_perm_unavailable
        AccessStatus.DISCONNECTED -> R.string.onb_perm_disconnected
        AccessStatus.UNSUPPORTED -> R.string.onb_perm_unsupported
    }
