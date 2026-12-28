package com.catsmoker.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catsmoker.app.R
import com.catsmoker.app.application.startup.ReleaseNotesEntry
import com.catsmoker.app.ui.components.BlurredAlertDialog

/**
 * Dialog showing "What's New" for the current app version.
 *
 * @param entry The release notes entry to display
 * @param onDismiss Callback when the dialog is dismissed
 */
@Composable
fun WhatsNewDialog(
    entry: ReleaseNotesEntry,
    onDismiss: () -> Unit
) {
    val scrollState = rememberScrollState()
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    BlurredAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(R.string.whats_new_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .heightIn(max = 400.dp)
                    .padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Version title
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = primaryColor,
                    fontWeight = FontWeight.Bold
                )

                // Features section
                if (entry.features.isNotEmpty()) {
                    SectionWithHeader(
                        title = stringResource(R.string.whats_new_features),
                        color = primaryColor,
                        items = entry.features
                    )
                }

                // Improvements section
                if (entry.improvements.isNotEmpty()) {
                    SectionWithHeader(
                        title = stringResource(R.string.whats_new_improvements),
                        color = Color(0xFF22C55E), // Green
                        items = entry.improvements
                    )
                }

                // Bug fixes section
                if (entry.bugFixes.isNotEmpty()) {
                    SectionWithHeader(
                        title = stringResource(R.string.whats_new_bug_fixes),
                        color = Color(0xFFF59E0B), // Amber
                        items = entry.bugFixes
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.whats_new_close),
                    color = primaryColor,
                    fontWeight = FontWeight.Medium
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = onSurface,
        textContentColor = onSurfaceVariant
    )
}

/**
 * A section with a header and bullet-point items.
 */
@Composable
private fun SectionWithHeader(
    title: String,
    color: Color,
    items: List<String>
) {
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = color,
            fontWeight = FontWeight.Bold
        )
        Column(
            modifier = Modifier.padding(start = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = color,
                        modifier = Modifier.padding(end = 8.dp, top = 1.dp)
                    )
                    Text(
                        text = item,
                        style = MaterialTheme.typography.bodySmall,
                        color = onSurfaceVariant,
                        lineHeight = 18.sp
                    )
                }
            }
        }
    }
}

/**
 * Preview for the What's New dialog.
 */
@Composable
@Preview(showBackground = true, backgroundColor = 0xFF000000)
fun WhatsNewDialogPreview() {
    androidx.compose.material3.MaterialTheme {
        val entry = ReleaseNotesEntry(
            version = "2.1.1",
            title = "CatSmoker 2.1.1",
            features = listOf("New Gaming Mode with per-game profiles"),
            improvements = listOf(
                "Updated target SDK to Android 15 (API 37)",
                "Improved thermal monitoring on newer devices"
            ),
            bugFixes = listOf(
                "Fixed crash when parsing certain GPU metrics",
                "Fixed overlay positioning on foldable devices"
            )
        )
        var show by remember { mutableStateOf(true) }
        if (show) {
            WhatsNewDialog(entry = entry, onDismiss = { show = false })
        }
    }
}