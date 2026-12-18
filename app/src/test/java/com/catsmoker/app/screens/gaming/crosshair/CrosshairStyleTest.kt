package com.catsmoker.app.screens.gaming.crosshair

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CrosshairStyleTest {

    @Test
    fun sanitizesNumericFieldsAndRejectsUnknownAssetIds() {
        val style = CrosshairStyle(
            assetId = "../outside.png",
            size = 500,
            opacity = 0,
            rotation = -1,
            thickness = 0,
            gap = 99,
            outlineThickness = -1,
            effectSpeed = 999
        ).sanitized()

        assertNull(style.assetId)
        assertEquals(CrosshairStyle.MAX_SIZE, style.size)
        assertEquals(CrosshairStyle.MIN_OPACITY, style.opacity)
        assertEquals(359, style.rotation)
        assertEquals(CrosshairStyle.MIN_THICKNESS, style.thickness)
        assertEquals(CrosshairStyle.MAX_GAP, style.gap)
        assertEquals(CrosshairStyle.MIN_OUTLINE, style.outlineThickness)
        assertEquals(CrosshairStyle.MAX_SPEED, style.effectSpeed)
    }

    @Test
    fun migratesDownloadedCatalogIdsToBundledAssets() {
        val normalized = CrosshairAssets.normalize("downloaded_scope12.png")

        assertEquals("scope12.png", normalized)
        assertEquals(true, CrosshairAssets.isResolvable(normalized))
    }

    @Test
    fun switchChangesActivePresetWithoutOverwritingEitherStyle() {
        val primary = CrosshairStyle(size = 32)
        val secondary = CrosshairStyle(size = 72, effect = CrosshairEffect.Pulse)
        val presets = CrosshairPresets(primary = primary, secondary = secondary)

        val switched = presets.swapped()

        assertEquals(secondary, switched.active)
        assertEquals(primary, switched.primary)
        assertEquals(secondary, switched.secondary)
    }

    @Test
    fun removingAnImportedAssetPreservesItsAppearance() {
        val style = CrosshairStyle(
            assetId = "import_ab12cd34.png",
            primaryColor = 0xFF00FF00.toInt(),
            size = 80,
            opacity = 55,
            effect = CrosshairEffect.Glow
        )

        val repaired = style.withoutAsset("import_ab12cd34.png")

        assertEquals(CrosshairAssets.DEFAULT_ASSET, repaired.assetId)
        assertEquals(style.primaryColor, repaired.primaryColor)
        assertEquals(style.size, repaired.size)
        assertEquals(style.opacity, repaired.opacity)
        assertEquals(style.effect, repaired.effect)
    }
}
