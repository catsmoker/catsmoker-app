package com.catsmoker.app.ui.components

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** Smallest size a screen title may step down to before it is ellipsized. */
private val HEADER_MIN_FONT_SIZE: TextUnit = 14.sp

/**
 * A screen header title that always stays on one line.
 *
 * Translated titles are routinely longer than the English ones — German compounds, Russian
 * "Редактировать файлы игры", Arabic's connected script — and the header also shares its row with
 * a back arrow and, on some screens, a trailing action. Wrapping to a second line pushed the whole
 * page down and, on the fixed-height permission checklists, squeezed the rows out of the viewport.
 *
 * [TextAutoSize.StepBased] steps the font down from [style]'s own size 1sp at a time until the full
 * title fits the width it is given, so the words stay complete and the row stays one line tall.
 * `TextOverflow.Ellipsis` is the last resort — only if the title still does not fit at
 * [HEADER_MIN_FONT_SIZE] does it truncate instead of wrapping.
 */
@Composable
fun HeaderTitle(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    minFontSize: TextUnit = HEADER_MIN_FONT_SIZE,
) {
    val maxFontSize = style.fontSize
    // StepBased rejects an inverted range; a caller whose style is already at or below the floor
    // (a dense compact header) simply keeps its size.
    val autoSize = if (maxFontSize.isSp && maxFontSize.value > minFontSize.value) {
        TextAutoSize.StepBased(
            minFontSize = minFontSize,
            maxFontSize = maxFontSize,
            stepSize = 1.sp,
        )
    } else {
        null
    }
    Text(
        text = text,
        modifier = modifier,
        color = color,
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        autoSize = autoSize,
    )
}
