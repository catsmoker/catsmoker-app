package com.catsmoker.app.ui.components

import com.catsmoker.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/**
 * The header-plus-content frame every screen except the main one is wrapped in.
 *
 * The back button is nullable rather than always drawn: the screens reached from the bottom bar have
 * nowhere to go back to, and an inert arrow there is worse than none. [trailingContent] is a
 * `RowScope` lambda so a screen can put its own action in the header without this having to know
 * about it.
 *
 * The title is a [HeaderTitle]: one line, auto-sized from `titleLarge` (22 sp) down to 14 sp so a
 * long translation never wraps onto a second line or collides with the trailing action.
 */
@Composable
fun ScreenScaffold(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .displayCutoutPadding()
    ) {
        // Shared Header. 12 dp outer padding + the IconButton's own 12 dp inset puts the arrow
        // glyph at 24 dp — the same edge as the content below; without a back button the title
        // aligns to that 24 dp edge directly.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.core_back),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(
                        start = if (onBack != null) 4.dp else 12.dp,
                        end = if (trailingContent != null) 8.dp else 0.dp,
                    )
            ) {
                HeaderTitle(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (trailingContent != null) {
                trailingContent()
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp)
                .imePadding(),
            content = content
        )
    }
}
