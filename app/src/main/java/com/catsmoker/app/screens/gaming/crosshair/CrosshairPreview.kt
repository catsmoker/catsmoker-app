package com.catsmoker.app.screens.gaming.crosshair

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * The mark, drawn by the same [CrosshairPainter] the overlay uses.
 *
 * Sharing the painter is the point: a preview that drifts from the overlay is the standard way a
 * crosshair editor ships something that looks wrong only after the user leaves the app. The preview
 * animates with a Compose transition only while an effect is selected, and that transition is bound to
 * composition — leaving the screen cancels it, which is why it is safe to animate here and not in the
 * overlay's own lifecycle.
 */
@Composable
internal fun CrosshairPreview(
    style: CrosshairStyle,
    modifier: Modifier = Modifier,
    animated: Boolean = true
) {
    val context = LocalContext.current
    val loader = remember { loader(context.applicationContext) }
    val bitmap = remember(style.assetId) { style.assetId?.let { loader.load(it) } }

    val phase = if (animated && style.effect != CrosshairEffect.None) {
        val transition = rememberInfiniteTransition(label = "crosshair-preview")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(periodMillis(style.effectSpeed).toInt(), easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "crosshair-phase"
        ).value
    } else {
        0.25f
    }

    val painter = remember { CrosshairPainter() }
    Canvas(modifier) {
        val side = size.minDimension
        drawIntoCanvas { canvas ->
            painter.draw(canvas.nativeCanvas, style, side, phase, bitmap)
        }
    }
}

private fun periodMillis(speedPercent: Int): Long =
    (4_000L - speedPercent.coerceIn(10, 200) * 20L).coerceIn(1_500L, 3_800L)

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface CrosshairLoaderEntryPoint {
    fun imageLoader(): CrosshairImageLoader
}

private fun loader(applicationContext: android.content.Context): CrosshairImageLoader =
    EntryPointAccessors.fromApplication(applicationContext, CrosshairLoaderEntryPoint::class.java)
        .imageLoader()
