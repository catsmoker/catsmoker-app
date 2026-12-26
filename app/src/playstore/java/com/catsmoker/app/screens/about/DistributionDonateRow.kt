package com.catsmoker.app.screens.about

import androidx.compose.runtime.Composable

/**
 * Play Store build: no Donate row.
 *
 * The Donate screen links to external payment methods (PayPal, Binance, crypto addresses), which
 * this distribution does not offer. Same-FQN no-op for the full build's row, so the shared About
 * page links without importing any donate UI.
 */
@Composable
internal fun DistributionDonateRow(onDonate: () -> Unit) {
    // Intentionally empty on Play.
}
