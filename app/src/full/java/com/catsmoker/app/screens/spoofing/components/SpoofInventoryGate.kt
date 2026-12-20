package com.catsmoker.app.screens.spoofing.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.catsmoker.app.R
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.permissions.FeatureRequirement
import com.catsmoker.app.ui.components.CatsmokerButton
import com.catsmoker.app.ui.components.RequirementDialog
import com.catsmoker.app.ui.components.SectionCard
import com.catsmoker.app.ui.components.rememberRequirementRequester

/**
 * The card both assignment screens show instead of an empty app list when local app inventory
 * access has not been granted.
 *
 * The list of installed apps is the opt-in, so without it there is nothing to pick from — and an
 * empty list with a fleeting toast read as "no apps installed". The grant goes through the same
 * live requirement gate the rest of the app uses, so opting in here and the Android permission
 * elsewhere can never disagree about what is allowed.
 */
@Composable
fun SpoofInventoryGateCard(onGranted: () -> Unit) {
    val appsTitle = stringResource(R.string.spoof_apps_title)
    val requester = rememberRequirementRequester()
    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.onb_inventory_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.onb_inventory_visibility),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            CatsmokerButton(
                onClick = {
                    requester.request(
                        listOf(FeatureRequirement.Consent(GamingAccessConsent.INVENTORY)),
                        appsTitle
                    ) { onGranted() }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.gt_grant_app_list))
            }
        }
    }
    RequirementDialog(requester = requester)
}
