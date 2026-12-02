package com.catsmoker.app.platform.permissions

enum class AccessStatus {
    VERIFYING, GRANTED, DENIED, UNAVAILABLE, DISCONNECTED, UNSUPPORTED;

    val isGranted: Boolean get() = this == GRANTED
}
