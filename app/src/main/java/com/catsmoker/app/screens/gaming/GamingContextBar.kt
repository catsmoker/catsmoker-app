package com.catsmoker.app.screens.gaming

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.catsmoker.app.R
import com.catsmoker.app.ui.components.InfoButton
import com.catsmoker.app.ui.components.InfoSection
import com.catsmoker.app.ui.components.InfoText
import com.catsmoker.app.ui.components.InfoTopic

@Composable
fun GamingContextBar(gameName: String?, onGlobal: () -> Unit, compact: Boolean = false) {
    val contextName = gameName ?: stringResource(R.string.gt_context_global)
    val help = if (gameName == null) R.string.gt_context_global_help else R.string.gt_context_game_help
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (gameName == null) Icons.Default.Public else Icons.Default.SportsEsports,
                contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(contextName,
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (compact) {
                InfoButton(
                    topic = InfoTopic(
                        name = InfoText.Res(R.string.Gaming_tools_title),
                        sections = listOf(InfoSection(InfoText.Literal(contextName), listOf(InfoText.Res(help))))
                    )
                )
            }
            if (gameName != null) TextButton(onClick = onGlobal) {
                Text(stringResource(R.string.gt_context_global))
            }
        }
        if (!compact) {
            Text(stringResource(help),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
