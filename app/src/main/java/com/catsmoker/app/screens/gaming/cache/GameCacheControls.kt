package com.catsmoker.app.screens.gaming.cache

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.catsmoker.app.R
import com.catsmoker.app.screens.gaming.GameSettingsStore
import com.catsmoker.app.screens.gaming.components.ExpandableToolCard
import com.catsmoker.app.ui.components.FeaturePurposeNotice
import com.catsmoker.app.ui.components.NoticeTone
import com.catsmoker.app.screens.gaming.components.InfoTopics
import com.catsmoker.app.screens.gaming.components.gamingOperationLabel
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch
import org.json.JSONObject

@EntryPoint
@InstallIn(SingletonComponent::class)
interface CacheControlsEntryPoint {
    fun settings(): GameSettingsStore
    fun preloader(): GameCachePreloader
}

@Composable
fun GameCacheControls(pkg: String?, gameName: String?) {
    if (pkg == null || LocalInspectionMode.current) {
        ExpandableToolCard(
            title = stringResource(R.string.gt_cache_experiment),
            subtitle = stringResource(R.string.gt_context_select_game),
            icon = Icons.Default.Memory,
            enabled = false,
            expandable = false
        )
        return
    }
    val context = LocalContext.current
    val entry = remember { EntryPointAccessors.fromApplication(context.applicationContext, CacheControlsEntryPoint::class.java) }
    val store = entry.settings()
    val selection by store.selection.collectAsStateWithLifecycle()
    val settings = if (selection.packageName == pkg) selection.settings else store.read(pkg)
    val scope = rememberCoroutineScope()
    val status by entry.preloader().status.collectAsStateWithLifecycle()
    val report = remember(status, pkg) { CacheUiReport.forGame(status, pkg) }
    val running = remember(status) { runCatching { JSONObject(status).optString("result") == "running" }.getOrDefault(false) }
    // Configuration-aware resources, captured here rather than inside the picker callback.
    val resources = androidx.compose.ui.platform.LocalResources.current
    var pickerPackage by rememberSaveable { mutableStateOf<String?>(null) }
    // Live view of the stored SAF grants. A document URI in prefs is only a memory of a picker
    // result: the grant can be revoked from system settings, so it is checked against the
    // provider's own record on resume and whenever the selection changes.
    var persistedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    fun readPersisted() {
        persistedUris = runCatching {
            context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission }
                .map { it.uri.toString() }
                .toSet()
        }.getOrDefault(emptySet())
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, pkg) {
        readPersisted()
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) readPersisted()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val expiredDocuments = remember(settings.cacheDocuments, persistedUris) {
        settings.cacheDocuments.filter { it !in persistedUris }
    }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val target = pickerPackage
        pickerPackage = null
        if (target == null || uris.isEmpty()) return@rememberLauncherForActivityResult
        val picked = uris.take(8)
        val admitted = picked.filter { uri ->
            com.catsmoker.app.platform.storage.SafGrants.takePersisted(context, uri, requireWrite = false)
        }.map { it.toString() }
        val rejected = picked.size - admitted.size
        if (rejected > 0) {
            Toast.makeText(
                context,
                resources.getString(R.string.gf_grant_lost_count, rejected),
                Toast.LENGTH_LONG
            ).show()
        }
        // Only entries the OS actually kept are stored, and entries that were already valid stay:
        // a failed pick must never wipe a working selection (nor leave a dead URI behind).
        val keptValid = store.read(target).cacheDocuments.filter { it in (runCatching {
            context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri.toString() }.toSet()
        }.getOrDefault(emptySet())) }
        val merged = (admitted + keptValid).distinct().take(8)
        if (merged.isNotEmpty() || admitted.isNotEmpty()) {
            // Capture the picker package; returning after a selection change cannot edit the new game.
            store.update(target) { it.copy(cacheDocuments = merged) }
        }
        readPersisted()
    }
    ExpandableToolCard(
        title = stringResource(R.string.gt_cache_experiment),
        subtitle = gameName ?: pkg,
        icon = Icons.Default.Memory,
        // The permissions and limit paragraphs moved into this sheet: an opt-in experiment does not
        // need its safety account on screen before the switch that turns it on.
        info = InfoTopics.cachePreload,
        // ...but the one claim the feature cannot make has to stay on the card: it fills a cache
        // and promises nothing about frames.
        notice = {
            FeaturePurposeNotice(R.string.notice_cache_preload, NoticeTone.Limitation)
        }
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Badge only. The game name is already the card's subtitle, and the explanation — what the
        // feature reads, what it needs, what it does not promise — is behind the amber warning
        // control in the header, which is what that icon is for.
        Text(stringResource(R.string.gt_cache_experimental_badge), color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(
            value = settings.cachePreload, role = Role.Switch,
            onValueChange = { enabled -> store.update(pkg) { it.copy(cachePreload = enabled) } }),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.gt_cache_enable), modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall)
            Switch(checked = settings.cachePreload, onCheckedChange = null)
        }
        if (settings.cachePreload && settings.cacheDocuments.isEmpty()) {
            // Nothing is picked yet, so the preloader has no documents to warm; the switch alone
            // must not read as "ready".
            Text(
                text = stringResource(R.string.gf_preload_not_ready),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HorizontalDivider()
        Text(stringResource(R.string.gt_cache_budget), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(8, 32, 64).forEach { size ->
                FilterChip(selected = settings.cacheBudgetMiB == size, onClick = {
                    store.update(pkg) { it.copy(cacheBudgetMiB = size) }
                }, label = { Text(stringResource(R.string.gt_cache_budget_value, size)) })
            }
        }
        TextButton(onClick = { pickerPackage = pkg; documents.launch(arrayOf("*/*")) }) {
            Text(stringResource(R.string.gt_cache_pick_assets))
        }
        Text(stringResource(R.string.gt_cache_document_count, settings.cacheDocuments.size),
            style = MaterialTheme.typography.bodySmall)
        // A grant revoked from system settings leaves the URI in prefs but unreadable; saying so
        // here is the difference between "picked 3 files" and "3 files that can actually be read".
        if (expiredDocuments.isNotEmpty()) {
            Text(
                text = stringResource(R.string.gf_uri_expired) + " (${expiredDocuments.size})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (settings.cacheDocuments.isNotEmpty()) TextButton(onClick = {
            store.update(pkg) { it.copy(cacheDocuments = emptyList()) }
        }) { Text(stringResource(R.string.gt_cache_clear_assets)) }
        HorizontalDivider()
        Text(stringResource(R.string.gt_cache_last_outcome), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(if (running && report?.result != "running") R.string.gt_cache_other_running
            else gamingOperationLabel(report?.result.orEmpty())))
        if (report != null) {
            Text(stringResource(R.string.gt_cache_read_value, report.bytes / (1024.0 * 1024.0)),
                style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.gt_cache_elapsed, report.elapsedMs), style = MaterialTheme.typography.bodySmall)
            if (report.skipped > 0) Text(stringResource(R.string.gt_cache_skipped, report.skipped),
                style = MaterialTheme.typography.bodySmall)
        }
        if (report?.result == "running") {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedButton(onClick = { entry.preloader().cancel() }) { Text(stringResource(R.string.gt_cache_cancel)) }
        } else {
            // A run with no readable document would warm nothing but the APKs; the button stays
            // available (the APK/obb path is still real) but the status line above says what is
            // missing, and an expired selection is refused instead of silently skipped.
            FilledTonalButton(enabled = settings.cachePreload && !running,
                onClick = {
                    readPersisted()
                    scope.launch { entry.preloader().preload(pkg) }
                }) {
                Text(stringResource(R.string.gt_cache_test_only))
            }
        }
        // The safety account lives in the info sheet; only the measured diagnostic line remains,
        // and only when there is a run to describe.
        if (report != null) Text(status, style = MaterialTheme.typography.bodySmall)
      }
    }
}
