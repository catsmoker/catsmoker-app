package com.catsmoker.app.screens.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfUpdaterAbiTest {

    @Test
    fun universalApkHasNoAbiToken() {
        assertFalse(isAbiQualifiedApkName("app-full-release.apk"))
        assertFalse(isAbiQualifiedApkName("app-full-universal-release.apk"))
    }

    @Test
    fun splitAbisMatchOnlyAsDelimitedTokens() {
        assertTrue(isAbiQualifiedApkName("app-full-arm64-v8a-release.apk"))
        assertTrue(isAbiQualifiedApkName("app-full-armeabi-v7a-release.apk"))
        assertTrue(isAbiQualifiedApkName("app-full-x86_64-release.apk"))
        assertTrue(isAbiQualifiedApkName("app-full-x86-release.apk"))
        assertFalse(isAbiQualifiedApkName("app-full-notarm64-v8a-release.apk"))
        assertFalse(isAbiQualifiedApkName("app-full-arm64-v8a_backup.apk"))
    }
}
