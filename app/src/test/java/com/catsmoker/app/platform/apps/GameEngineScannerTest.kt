package com.catsmoker.app.platform.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The pure half of [GameEngineScanner]: library and activity names in, engine out. The
 * Android-bound scan is exercised by installing a game; this pins the signature rules so a
 * renamed library or a dropped activity cannot silently stop the scanner from classifying.
 */
class GameEngineScannerTest {

    @Test
    fun unityNativeLibsClassifyAsUnity() {
        assertEquals(GameEngine.UNITY, GameEngineScanner.detectEngine(listOf("libunity.so"), emptyList()))
        assertEquals(GameEngine.UNITY, GameEngineScanner.detectEngine(listOf("libil2cpp.so"), emptyList()))
    }

    @Test
    fun unityPlayerActivityClassifiesAsUnity() {
        assertEquals(
            GameEngine.UNITY,
            GameEngineScanner.detectEngine(emptyList(), listOf(GameEngineScanner.UNITY_PLAYER_ACTIVITY))
        )
    }

    @Test
    fun unrealNativeLibsClassifyAsUnreal() {
        assertEquals(GameEngine.UNREAL, GameEngineScanner.detectEngine(listOf("libUE4.so"), emptyList()))
        assertEquals(GameEngine.UNREAL, GameEngineScanner.detectEngine(listOf("libUnreal.so"), emptyList()))
    }

    @Test
    fun unrealGameActivityClassifiesAsUnreal() {
        assertEquals(
            GameEngine.UNREAL,
            GameEngineScanner.detectEngine(emptyList(), listOf(GameEngineScanner.UNREAL_GAME_ACTIVITY))
        )
    }

    @Test
    fun unrelatedAppIsNeitherEngine() {
        assertNull(
            GameEngineScanner.detectEngine(
                listOf("libandroidx.graphics.path.so", "libsqlite.so"),
                listOf("com.example.app.MainActivity")
            )
        )
        assertNull(GameEngineScanner.detectEngine(emptyList(), emptyList()))
    }
}
