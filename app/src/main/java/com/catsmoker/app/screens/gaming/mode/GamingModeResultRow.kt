package com.catsmoker.app.screens.gaming.mode

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * One line of the gaming-mode result list.
 *
 * @param applied whether the change this row describes actually landed on the device. A row that
 *   did not land keeps the check mark off and greys the value out, so an optimization the ROM
 *   refused can never read as a success.
 * @param reason why this row cannot apply here (chipset, Android version, missing grant). Shown
 *   as a small second line so a row the device cannot honor reads as unavailable rather than
 *   disappearing entirely. Null means applicable — no reason line is shown.
 */
@Composable
fun GamingModeResultRow(label: String, value: String, applied: Boolean = true, reason: String? = null) {
    val accent = if (applied) MaterialTheme.colorScheme.primary else Color(0xFF9E9E9E)
    Column(modifier = Modifier.fillMaxWidth()) {
        // The value is capped at just over half the row and measured before the label's weight:
        // an unweighted value Text measured with the full row width would otherwise push the
        // label's weighted Row down to a single character per line (seen on a Spanish build with
        // "Se controla manualmente en las opciones para desarrolladores": "Descartar" rendered
        // vertically, one letter per line).
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val valueMaxWidth = maxWidth * 0.46f
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (applied) Icons.Default.Check else Icons.Default.Remove,
                            null,
                            tint = accent,
                            modifier = Modifier.size(10.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = label,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                        fontSize = 13.sp
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = value,
                    color = accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = valueMaxWidth)
                )
            }
        }
        if (reason != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = reason,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}
