package com.catsmoker.app.screens.about

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.catsmoker.app.R

/**
 * Full (GitHub) build: the About page offers the Donate destination.
 *
 * Same-FQN seam as the playstore no-op. Donations are external payment links (PayPal, Binance,
 * crypto), so the Play build shows no such row.
 */
@Composable
internal fun DistributionDonateRow(onDonate: () -> Unit) {
    AboutRow(
        title = stringResource(R.string.donate_title),
        imageVector = Icons.Default.Favorite,
        onClick = onDonate
    )
}
