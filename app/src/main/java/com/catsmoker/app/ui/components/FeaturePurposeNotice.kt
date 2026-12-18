package com.catsmoker.app.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * What a [FeaturePurposeNotice] is claiming, which fixes its colour.
 *
 * The tone is a statement about the *text*, not about the feature's quality: a feature can be
 * entirely legitimate and still carry a limitation the user has to hold in mind. Nothing here is
 * allowed to imply that Google Play or a game publisher has approved anything — the green tone says
 * "this is what the feature does", never "this is safe" or "this is permitted".
 */
enum class NoticeTone {
    /** A verified, factual statement about what the feature does. */
    Info,

    /** A limitation, or a responsible-use expectation that does not belong to the app alone. */
    Limitation,

    /** A genuine risk or hard restriction: data loss, another app's state, a locked capability. */
    Critical
}

/**
 * One permanently visible line stating what a feature actually does.
 *
 * This exists because a card title alone is a claim without a scope: "Resolution" does not say
 * whether it changes the device or the game, and "Crosshair" does not say that the mark is drawn
 * over another app rather than inside it. Each notice is written from the implementation, so it can
 * be checked against the source — and each one is checked in the audit that added it.
 *
 * Why it is drawn as a compact row rather than a box:
 *  - It has to survive collapse *and* expansion, so it cannot live inside an expandable body. Hosts
 *    pass it into [com.catsmoker.app.screens.gaming.components.ExpandableToolCard]'s `notice` slot,
 *    which renders under the header in both states.
 *  - It must not become a wall of text. One sentence, semibold, 11 sp, and a tinted background are
 *    enough to read as a statement rather than as body copy, and they cost ~28 dp.
 *  - It is never a dialog and never an acknowledgement. A clarification the user has to dismiss is
 *    one they will dismiss without reading.
 *
 * Colours are chosen per theme by luminance rather than hard-coded, because the light palette's
 * surface is near-white and the dark palette's is near-black: one tone cannot carry a 4.5:1 contrast
 * on both. The dark variants are the same hues lightened, not different meanings.
 *
 * @param text the localized notice. Short by rule: one sentence, ideally under 60 characters, so it
 *   stays one or two lines on a 320 dp phone at a large font scale.
 * @param tone what the sentence is claiming; decides colour and the default glyph.
 * @param icon overrides the tone's default glyph where a more specific one reads better (a lock for
 *   authorized access, for example).
 */
@Composable
fun FeaturePurposeNotice(
    @StringRes text: Int,
    tone: NoticeTone = NoticeTone.Info,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null
) {
    val accent = tone.accentColor()
    val glyph = icon ?: when (tone) {
        NoticeTone.Info -> Icons.Outlined.Info
        NoticeTone.Limitation -> Icons.Outlined.Warning
        NoticeTone.Critical -> Icons.Outlined.ReportProblem
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            // A tint, not a fill: the card's own surface stays the background, so the notice reads
            // as a label on the card instead of as a second panel inside it.
            .background(accent.copy(alpha = 0.10f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(glyph, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = stringResource(text),
            // SemiBold is what keeps it a statement rather than fine print; the tone colour is the
            // second signal, so the row still reads if a theme flattens the hue.
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = accent
        )
    }
}

/**
 * The tone's accent, chosen against the current surface.
 *
 * [luminance] is used rather than a theme flag so a dynamic-colour scheme that happens to be light
 * gets the dark-on-light accent too.
 */
@Composable
private fun NoticeTone.accentColor(): Color {
    val onLightSurface = MaterialTheme.colorScheme.background.luminance() > 0.5f
    return when (this) {
        NoticeTone.Info ->
            if (onLightSurface) Color(0xFF1B6B3A) else Color(0xFF5BD689)
        NoticeTone.Limitation ->
            if (onLightSurface) Color(0xFF8A5A00) else Color(0xFFFFC64D)
        NoticeTone.Critical ->
            if (onLightSurface) Color(0xFFB3261E) else Color(0xFFFF6B6B)
    }
}
