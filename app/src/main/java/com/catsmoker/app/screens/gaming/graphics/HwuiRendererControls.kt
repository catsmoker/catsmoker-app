package com.catsmoker.app.screens.gaming.graphics

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.catsmoker.app.screens.gaming.components.RequirementNoticeAction
import com.catsmoker.app.R
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.screens.gaming.components.ExpandableToolCard
import com.catsmoker.app.screens.gaming.display.VariantDisplayBackend
import com.catsmoker.app.screens.gaming.mode.commitRecoveryRecord
import com.catsmoker.app.ui.components.FeatureAvailability
import com.catsmoker.app.ui.theme.CatsmokerSpacing
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class HwuiRenderer(val property: String, val label: Int) {
    DEFAULT("", R.string.gt_hwui_default),
    SKIA_GL("skiagl", R.string.gt_hwui_gl),
    SKIA_VULKAN("skiavk", R.string.gt_hwui_vk)
}

internal data class HwuiState(
    val current: String? = null,
    val canWrite: Boolean = false,
    val canRestore: Boolean = false,
    val status: Int? = null
)

@Singleton
internal class HwuiRendererController @Inject constructor(
    @ApplicationContext context: Context,
    private val shell: ShellRunner,
    variant: VariantDisplayBackend
) {
    // Keep this device-wide privileged experiment in the same edition as the low-level display tools.
    val enabled = variant.usesHiddenInterfaces
    val hasVulkan = context.packageManager.hasSystemFeature("android.hardware.vulkan.version")
    private val recovery = context.getSharedPreferences("hwui_renderer_recovery", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    suspend fun read(renderer: HwuiRenderer? = null, restore: Boolean = false): HwuiState =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!enabled) return@withLock HwuiState(status = R.string.gt_hwui_edition)
                val available = shell.hasPrivilege()
                val current = property()
                val original = recovery.getString("original", null)
                val requested = recovery.getString("requested", null)
                val previous = recovery.getString("previous", null)
                val state = HwuiState(current, available, original != null)
                if (!restore && renderer == null) return@withLock state
                val desired = if (restore) original else renderer?.property
                if (desired == null) return@withLock state
                if (!available) return@withLock state.copy(status = R.string.gt_audio_unavailable)
                if (current == null || (renderer == HwuiRenderer.SKIA_VULKAN && !hasVulkan)) {
                    return@withLock state.copy(status = R.string.gt_hwui_failed)
                }
                withContext(NonCancellable) {
                    if (original != null && current != requested && current != previous) {
                        val cleared = restore && clear()
                        return@withContext state.copy(
                            canRestore = !cleared, status = R.string.gt_hwui_changed
                        )
                    }
                    if (current == desired) {
                        val cleared = restore && clear()
                        return@withContext state.copy(
                            canRestore = original != null && !cleared,
                            status = if (restore && !cleared) R.string.gt_hwui_failed else R.string.gt_hwui_unchanged
                        )
                    }
                    if (!restore && !recovery.commitRecoveryRecord {
                            putString("original", original ?: current)
                            putString("previous", current)
                            putString("requested", desired)
                        }
                    ) return@withContext state.copy(status = R.string.gt_hwui_failed)
                    val result = shell.execPrivilegedOnly("setprop", PROPERTY, desired)
                    val observed = property()
                    val verified = result.isSuccess && observed == desired
                    val journalOk = if (verified && restore) {
                        clear()
                    } else if (verified) {
                        recovery.commitRecoveryRecord { putString("previous", desired) }
                    } else false
                    state.copy(
                        current = observed,
                        canRestore = !(restore && journalOk),
                        status = if (verified && journalOk) R.string.gt_hwui_restart else R.string.gt_hwui_failed
                    )
                }
            }
        }

    private suspend fun property(): String? =
        shell.execSafeResult("getprop", PROPERTY).let { if (it.isSuccess) it.stdout.trim() else null }

    private fun clear() = recovery.commitRecoveryRecord { clear() }

    private companion object {
        const val PROPERTY = "debug.hwui.renderer"
    }
}

@HiltViewModel
internal class HwuiRendererViewModel @Inject constructor(private val controller: HwuiRendererController) : ViewModel() {
    private val result = MutableStateFlow(HwuiState())
    val state = result.asStateFlow()
    val hasVulkan = controller.hasVulkan
    val availableInEdition = controller.enabled
    var busy by mutableStateOf(false)
        private set

    fun load(renderer: HwuiRenderer? = null, restore: Boolean = false) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                result.value = controller.read(renderer, restore)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun HwuiRendererCard(
    hasPrivilege: Boolean,
    vm: HwuiRendererViewModel = hiltViewModel(),
    /** Opens the Root/Shizuku request from the locked line instead of only naming the need. */
    onRequestPrivilege: (() -> Unit)? = null
) {
    ExpandableToolCard(
        title = stringResource(R.string.gt_hwui_title),
        subtitle = stringResource(R.string.gt_hwui_scope),
        icon = Icons.Default.Layers,
        availability = when {
            !vm.availableInEdition -> FeatureAvailability.EditionUnavailable
            !hasPrivilege -> FeatureAvailability.PermissionRequired
            else -> FeatureAvailability.Available
        }
    ) {
        val state by vm.state.collectAsStateWithLifecycle()
        var loadedWithPrivilege by rememberSaveable { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(vm, hasPrivilege, vm.busy) {
            if (!vm.busy && loadedWithPrivilege != hasPrivilege) {
                loadedWithPrivilege = hasPrivilege
                vm.load()
            }
        }
        val canWrite = hasPrivilege && state.canWrite && !vm.busy
        val current = state.current
        if (current != null) {
            val known = HwuiRenderer.entries.find { it.property == current }
            val label = if (known != null) stringResource(known.label) else current
            Text(stringResource(R.string.gt_hwui_current, label))
            var selected by rememberSaveable(current) { mutableStateOf(known ?: HwuiRenderer.DEFAULT) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                FilterChip(
                    selected = selected == HwuiRenderer.DEFAULT,
                    onClick = { selected = HwuiRenderer.DEFAULT },
                    enabled = canWrite,
                    label = { Text(stringResource(HwuiRenderer.DEFAULT.label)) }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CatsmokerSpacing.CardGap)
            ) {
                RendererLogoButtons.forEach { option ->
                    val supported = option != HwuiRenderer.SKIA_VULKAN || vm.hasVulkan
                    RendererLogoButton(
                        option = option,
                        selected = selected == option,
                        enabled = canWrite && supported,
                        modifier = Modifier.weight(1f),
                        onClick = { selected = option }
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                Button(
                    onClick = { vm.load(selected) },
                    enabled = canWrite && selected.property != current &&
                        (selected != HwuiRenderer.SKIA_VULKAN || vm.hasVulkan)
                ) {
                    Text(stringResource(R.string.gt_hwui_apply))
                }
            }
            if (!hasPrivilege) {
                val text = stringResource(R.string.gt_needs_root_shizuku_change)
                if (onRequestPrivilege != null) {
                    RequirementNoticeAction(
                        text = text,
                        actionLabel = stringResource(R.string.core_grant),
                        onAction = onRequestPrivilege
                    )
                } else {
                    Text(text)
                }
            }
        }
        if (state.canRestore) {
            TextButton(onClick = { vm.load(restore = true) }, enabled = canWrite) {
                Text(stringResource(R.string.gt_hwui_restore))
            }
        }
        val context = LocalContext.current
        val restartMessage = stringResource(R.string.gt_hwui_restart)
        var toasted by rememberSaveable { mutableStateOf<Int?>(null) }
        LaunchedEffect(state.status) {
            val status = state.status
            when {
                status == null -> toasted = null
                status == R.string.gt_hwui_restart && status != toasted -> {
                    Toast.makeText(context, restartMessage, Toast.LENGTH_LONG).show()
                    toasted = status
                }
            }
        }
        // The restart hint is announced as a toast so it stays visible after the card scrolls away.
        state.status?.takeIf { it != R.string.gt_hwui_restart }?.let { Text(stringResource(it)) }
        if (state.status != R.string.gt_hwui_edition) {
            TextButton(onClick = { vm.load() }, enabled = !vm.busy) { Text(stringResource(R.string.gt_audio_refresh)) }
        }
    }
}

private val RendererLogoButtons = listOf(HwuiRenderer.SKIA_GL, HwuiRenderer.SKIA_VULKAN)

/**
 * A renderer is picked by its API mark, which reads faster than two near-identical labels. The
 * mark is drawn into the drawable folder rather than fetched, so the choice works offline and
 * carries the same tint as the rest of the card.
 */
@Composable
private fun RendererLogoButton(
    option: HwuiRenderer,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val contentColor = when {
        !enabled -> colors.onSurface.copy(alpha = 0.38f)
        selected -> colors.onSecondaryContainer
        else -> colors.onSurfaceVariant
    }
    Surface(
        modifier = modifier
            .heightIn(min = 76.dp)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.secondaryContainer else colors.surfaceVariant.copy(alpha = 0.35f),
        contentColor = contentColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(
                    if (option == HwuiRenderer.SKIA_VULKAN) R.drawable.ic_logo_vulkan else R.drawable.ic_logo_opengl
                ),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .alpha(if (enabled) 1f else 0.4f),
                contentScale = ContentScale.Fit
            )
            Spacer(Modifier.height(8.dp))
            Text(stringResource(option.label), style = MaterialTheme.typography.labelMedium)
        }
    }
}
