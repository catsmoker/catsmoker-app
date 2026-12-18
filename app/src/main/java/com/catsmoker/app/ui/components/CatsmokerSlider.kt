package com.catsmoker.app.ui.components

import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Material 3 slider whose thumb is driven by a [androidx.compose.material3.SliderState].
 *
 * The value-based `Slider` overload is deprecated in Material 3 1.5; the state overload is the
 * supported entry point. This keeps the call sites reading a plain hoisted value: the state is
 * created from it and re-synced whenever the caller changes it (a preset applied elsewhere, a
 * reset button), which the deprecated shim never did.
 *
 * Sleek Gaming Pro: primary accent, tonal track.
 */
@Composable
fun CatsmokerSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderDefaults.colors(
        thumbColor = MaterialTheme.colorScheme.primary,
        activeTrackColor = MaterialTheme.colorScheme.primary,
        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
        activeTickColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
        inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f),
        disabledThumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
        disabledActiveTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
        disabledInactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    )
) {
    val state = rememberSliderState(value = value, steps = steps, trackRange = valueRange)
    SideEffect {
        if (state.value != value) state.value = value
    }
    Slider(
        state = state,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
        colors = colors
    )
}
