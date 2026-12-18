package com.catsmoker.app.ui.components

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import com.catsmoker.app.R

/** A presentation state supplied by the feature's existing capability and permission checks. */
enum class FeatureAvailability(@StringRes val message: Int? = null) {
    Available,
    PermissionRequired,
    Unsupported(R.string.feature_unsupported_device),
    EditionUnavailable(R.string.feature_unavailable_edition);

    val isIncompatible: Boolean get() = message != null
}

private val grayscale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

fun Modifier.featureAppearance(availability: FeatureAvailability): Modifier =
    if (availability.isIncompatible) graphicsLayer {
        colorFilter = grayscale
        alpha = 0.82f
    } else this

@Composable
fun FeatureAvailabilityNote(availability: FeatureAvailability, modifier: Modifier = Modifier) {
    availability.message?.let {
        Text(
            stringResource(it),
            modifier = modifier,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
