package com.catsmoker.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * [enabled] dims the container for ordinary disabled states. [availability] desaturates the
 * whole surface for incompatibility; callers with interactive content also gate its actions.
 *
 * Sleek Gaming Pro grammar:
 * - 18.dp corner radius (was 20)
 * - 1.dp tonal border using outlineVariant
 * - liquidGlassFinish with reflection on surface
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: Dp = 16.dp,
    availability: FeatureAvailability = FeatureAvailability.Available,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = modifier
            .fillMaxWidth()
            .featureAppearance(availability),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = if (enabled) colors.surface else colors.surface.copy(alpha = 0.5f)
        ),
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .liquidGlassFinish(shape, enabled = enabled)
                .padding(contentPadding),
            content = content
        )
    }
}