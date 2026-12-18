package com.catsmoker.app.screens.legal

import com.catsmoker.app.R

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.catsmoker.app.ui.components.ScreenScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Third-party license inventory, moved out of Settings (Help & Info) into About → Legal.
 *
 * This is a full screen rather than a dialog because the list scrolls: the old alert dialog
 * squeezed everything into a small box and offered a "Later" button, which made no sense for
 * a reference document (there is nothing to postpone). The header's "Close" action and the
 * system back gesture both return to About.
 *
 * License names and library names are proper nouns, so they live in untranslated string
 * resources; only the surrounding chrome is localized.
 */
@Composable
fun LicensesRoute(onBack: () -> Unit) {
    LicensesScreen(onBack = onBack)
}

@Composable
fun LicensesScreen(onBack: () -> Unit) {
    var viewing by remember { mutableStateOf<ShippedLicenseText?>(null) }
    ScreenScaffold(
        title = stringResource(R.string.about_licenses_title),
        subtitle = stringResource(R.string.about_licenses_subtitle),
        trailingContent = {
            TextButton(onClick = onBack) {
                Text(
                    text = stringResource(R.string.info_close),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Text(
                    text = stringResource(R.string.about_licenses_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // A license inventory is a reference document, not a set of controls: it uses
                // the same plain heading + body typography as the Privacy/Terms screens instead
                // of informational-only cards (CODING_STYLE "no informational-only cards").
                licenseEntries().forEach { entry ->
                    Column {
                        Text(
                            text = entry.license,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = entry.components,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
                // The texts below ship in full under assets/licenses/ and are read at runtime —
                // the CVar corpus would otherwise be an unattributed third-party work inside a
                // proprietary-looking binary, which is exactly what its MIT license forbids.
                Text(
                    text = stringResource(R.string.about_license_shipped_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Text(
                    text = stringResource(R.string.about_license_shipped_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                shippedLicenseTexts().forEach { entry ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClickLabel = stringResource(R.string.about_license_view_text)) {
                                viewing = entry
                            }
                    ) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.about_license_view_text),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.about_copyright),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                )
            }
        }
    }
    viewing?.let { entry ->
        ShippedLicenseTextDialog(entry = entry, onDismiss = { viewing = null })
    }
}

/** One license and the libraries that ship under it. */
private data class LicenseEntry(val license: String, val components: String)

/** A license text shipped whole under `assets/licenses/`, openable in place. */
private data class ShippedLicenseText(val title: String, val assetFile: String)

/**
 * Resolved at composition so a language switch re-reads every row. The ads entry names the
 * SDK this distribution actually bundles: Start.io in the full build, AdMob in the Play build.
 */
@Composable
private fun licenseEntries(): List<LicenseEntry> = listOf(
    LicenseEntry(
        license = stringResource(R.string.about_license_apache),
        components = stringResource(R.string.about_license_apache_libs)
    ),
    LicenseEntry(
        license = stringResource(R.string.about_license_google),
        components = stringResource(R.string.about_license_google_libs)
    ),
    LicenseEntry(
        license = stringResource(R.string.about_license_ads),
        components = stringResource(R.string.about_license_ads_components)
    )
)

/**
 * Every file under assets/licenses/, named by its exact asset name — the surfacing test walks
 * that directory and fails if a shipped text is missing from this list.
 */
@Composable
private fun shippedLicenseTexts(): List<ShippedLicenseText> = listOf(
    ShippedLicenseText(
        title = stringResource(R.string.about_license_wuwa_cvars),
        assetFile = "b3rr7-wuwa-config.txt"
    ),
    ShippedLicenseText(
        title = stringResource(R.string.about_license_cl_gfx),
        assetFile = "xenxaarn-cl-gfx.txt"
    ),
    ShippedLicenseText(
        title = stringResource(R.string.about_license_kyant_backdrop),
        assetFile = "kyant-backdrop.txt"
    ),
    ShippedLicenseText(
        title = stringResource(R.string.about_license_kyant_shapes),
        assetFile = "kyant-shapes.txt"
    ),
    ShippedLicenseText(
        title = stringResource(R.string.about_license_volume_plus_plus),
        assetFile = "noel-volume-plus-plus.txt"
    ),
    ShippedLicenseText(
        title = stringResource(R.string.about_license_audio_focus_mixer),
        assetFile = "milkei-audio-focus-mixer.txt"
    ),
    ShippedLicenseText(
        title = stringResource(R.string.about_license_amply),
        assetFile = "agentkosticka-amply.txt"
    ),
    ShippedLicenseText(
        title = stringResource(R.string.about_license_splitaudio),
        assetFile = "splitaudio-approute.txt"
    )
)

/**
 * The full text of one shipped license, read straight from assets so the dialog can never
 * drift from the bytes that actually ship.
 */
@Composable
private fun ShippedLicenseTextDialog(entry: ShippedLicenseText, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text by produceState(initialValue = "", entry) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("licenses/${entry.assetFile}").bufferedReader().use { it.readText() }
            }.getOrDefault("")
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.info_close)) }
        },
        title = {
            Text(text = entry.title, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    )
}
