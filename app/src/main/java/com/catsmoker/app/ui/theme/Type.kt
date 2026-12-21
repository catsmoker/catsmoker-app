package com.catsmoker.app.ui.theme

import com.catsmoker.app.R

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.catsmoker.app.application.appearance.LocaleHelper

val NdotFontFamily = FontFamily(
    Font(R.font.ndot57_regular, FontWeight.Normal),
    Font(R.font.ndot57_caps_regular, FontWeight.Bold)
)

/** Latin Extended + Cyrillic dot-matrix display face (Turkish, Polish, Vietnamese, Russian, Ukrainian). */
private val MatrixSansFontFamily = FontFamily(
    Font(R.font.matrix_sans_print, FontWeight.Normal),
    Font(R.font.matrix_sans_print, FontWeight.Bold)
)

/** Arabic/Persian display face with full cursive shaping (Vazirmatn). */
private val VazirmatnFontFamily = FontFamily(
    Font(R.font.vazirmatn, FontWeight.Normal),
    Font(R.font.vazirmatn, FontWeight.Bold)
)

/** Devanagari display face (Noto Sans Devanagari). */
private val DevanagariFontFamily = FontFamily(
    Font(R.font.noto_sans_devanagari, FontWeight.Normal),
    Font(R.font.noto_sans_devanagari, FontWeight.Bold)
)

/** Thai display face (Noto Sans Thai). */
private val ThaiFontFamily = FontFamily(
    Font(R.font.noto_sans_thai, FontWeight.Normal),
    Font(R.font.noto_sans_thai, FontWeight.Bold)
)

/** Japanese 16x16 dot-gothic display face (DotGothic16). */
private val JapaneseFontFamily = FontFamily(
    Font(R.font.dotgothic16, FontWeight.Normal),
    Font(R.font.dotgothic16, FontWeight.Bold)
)

/** Korean pixel display face (Galmuri11). */
private val KoreanFontFamily = FontFamily(
    Font(R.font.galmuri11, FontWeight.Normal),
    Font(R.font.galmuri11, FontWeight.Bold)
)

/** Simplified Chinese display face (subset of Noto Sans SC). */
private val SimplifiedChineseFontFamily = FontFamily(
    Font(R.font.noto_sans_sc, FontWeight.Normal),
    Font(R.font.noto_sans_sc, FontWeight.Bold)
)

/** Traditional Chinese display face (subset of Noto Sans TC). */
private val TraditionalChineseFontFamily = FontFamily(
    Font(R.font.noto_sans_tc, FontWeight.Normal),
    Font(R.font.noto_sans_tc, FontWeight.Bold)
)

/** Default (English + fully NDot-covered Latin) typography, kept for previews/callers. */
val Typography = buildTypography(NdotFontFamily)

private fun buildTypography(
    displayFamily: FontFamily,
    leading: Float = 1f,
    tracking: Float = 1f,
    bodyLeading: Float = 1f
): Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 57.sp,
        lineHeight = (64f * leading).sp,
        letterSpacing = (-0.25f * tracking).sp
    ),
    displayMedium = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 45.sp,
        lineHeight = (52f * leading).sp,
        letterSpacing = 0.sp
    ),
    headlineLarge = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 32.sp,
        lineHeight = (40f * leading).sp,
        letterSpacing = 0.sp
    ),
    titleLarge = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 22.sp,
        lineHeight = (28f * leading).sp,
        letterSpacing = 0.sp
    ),
    titleMedium = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = (24f * leading).sp,
        letterSpacing = (0.15f * tracking).sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = (24f * bodyLeading).sp,
        letterSpacing = 0.5.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = (20f * bodyLeading).sp,
        letterSpacing = 0.25.sp
    ),
    labelLarge = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = (20f * leading).sp,
        letterSpacing = (0.1f * tracking).sp
    ),
    labelSmall = TextStyle(
        fontFamily = displayFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = (16f * leading).sp,
        letterSpacing = (0.5f * tracking).sp
    )
)

/**
 * Typography for the active in-app locale.
 *
 * English and Latin languages whose glyphs NDot 57 already covers keep the existing NDot
 * display font. Scripts NDot does not cover switch to a bundled OFL face; complex scripts also
 * get extra leading and zero letter-spacing so stacked marks (Vietnamese), matras (Devanagari,
 * Thai) and Arabic/Persian shaping never clip or detach. Body text stays on the system
 * sans-serif family for readability.
 */
@Composable
fun catsmokerTypography(): Typography {
    val tag = LocaleHelper.effectiveLanguageTag(LocalContext.current)
    return remember(tag) {
        when (tag) {
            "vi" -> buildTypography(MatrixSansFontFamily, leading = 1.10f, tracking = 0f, bodyLeading = 1.06f)
            "tr", "pl", "ru", "uk" -> buildTypography(MatrixSansFontFamily)
            "ar", "fa" -> buildTypography(VazirmatnFontFamily, leading = 1.18f, tracking = 0f, bodyLeading = 1.12f)
            "hi" -> buildTypography(DevanagariFontFamily, leading = 1.32f, tracking = 0f, bodyLeading = 1.20f)
            "th" -> buildTypography(ThaiFontFamily, leading = 1.26f, tracking = 0f, bodyLeading = 1.16f)
            "ja" -> buildTypography(JapaneseFontFamily, leading = 1.08f)
            "ko" -> buildTypography(KoreanFontFamily, leading = 1.08f)
            "zh" -> buildTypography(SimplifiedChineseFontFamily, leading = 1.08f)
            "zh-Hant" -> buildTypography(TraditionalChineseFontFamily, leading = 1.08f)
            else -> Typography
        }
    }
}
