package com.catsmoker.app.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBoxScope
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetDefaults
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.content.ContextCompat
import java.util.function.Consumer

/**
 * Shared visual constants for in-app pop-up background blur and darker-dim fallback.
 */
object PopupBackdropDefaults {
    val BlurRadius: Dp = 20.dp
    const val DimAmountWithBlur: Float = 0.28f
    const val DimAmountFallback: Float = 0.65f
    const val ScrimAlphaWithBlur: Float = 0.28f
    const val ScrimAlphaFallback: Float = 0.65f
    const val AnimationDurationMs: Int = 180
}

/**
 * Reference-counted tracker for background blur applied by [PopupBlurHost] via `Modifier.blur`
 * (`RenderEffect` on API 31+).
 *
 * Used for:
 * - Compose `Popup`-based menus (`DropdownMenu`, `ExposedDropdownMenu`), whose popup window only
 *   wraps the menu bounds and therefore cannot use `FLAG_BLUR_BEHIND` across the whole screen.
 *   These register with `drawScrim = true` so [PopupBlurHost] also draws the dim/fallback scrim.
 * - Dialogs and modal bottom sheets on API 31+ devices where `WindowManager.isCrossWindowBlurEnabled`
 *   is `false` (e.g., `mBlurEnabled=false` in WindowManager). These register with `drawScrim = false`
 *   because their own window/sheet already draws the dim scrim.
 *
 * Stacked pop-ups each hold a distinct token; the blur stays active until the last token is
 * released via `DisposableEffect.onDispose` (on dismiss, back press, outside tap, or rotation).
 */
@Stable
class PopupBlurController {
    private val blurOnlyTokens = mutableStateListOf<Any>()
    private val blurAndScrimTokens = mutableStateListOf<Any>()

    val hasActiveBlur: Boolean
        get() = blurOnlyTokens.isNotEmpty() || blurAndScrimTokens.isNotEmpty()

    val hasActiveScrim: Boolean
        get() = blurAndScrimTokens.isNotEmpty()

    fun acquire(token: Any, drawScrim: Boolean) {
        val target = if (drawScrim) blurAndScrimTokens else blurOnlyTokens
        if (!target.contains(token)) {
            target.add(token)
        }
    }

    fun release(token: Any) {
        blurOnlyTokens.remove(token)
        blurAndScrimTokens.remove(token)
    }
}

val LocalPopupBlurController = compositionLocalOf<PopupBlurController?> { null }

/**
 * Observes whether system power save (battery saver) mode is currently enabled.
 */
@Composable
fun rememberIsPowerSaveMode(): Boolean {
    val context = LocalContext.current
    val powerManager = remember(context) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    var isPowerSave by remember(powerManager) {
        mutableStateOf(powerManager?.isPowerSaveMode == true)
    }
    DisposableEffect(context, powerManager) {
        if (powerManager == null) return@DisposableEffect onDispose {}
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                isPowerSave = powerManager.isPowerSaveMode
            }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        isPowerSave = powerManager.isPowerSaveMode
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
                // Already unregistered; nothing left to release.
            }
        }
    }
    return isPowerSave
}

/**
 * Observes [WindowManager.isCrossWindowBlurEnabled] on Android 12+ (API 31+).
 * Always returns `false` on older API levels.
 */
@Composable
fun rememberCrossWindowBlurEnabled(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false

    val context = LocalContext.current
    val windowManager = remember(context) {
        context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    }
    var enabled by remember(windowManager) {
        mutableStateOf(windowManager?.isCrossWindowBlurEnabled == true)
    }
    DisposableEffect(context, windowManager) {
        if (windowManager == null) return@DisposableEffect onDispose {}
        val listener = Consumer<Boolean> { isEnabled ->
            enabled = isEnabled
        }
        val executor = ContextCompat.getMainExecutor(context)
        windowManager.addCrossWindowBlurEnabledListener(executor, listener)
        enabled = windowManager.isCrossWindowBlurEnabled
        onDispose {
            windowManager.removeCrossWindowBlurEnabledListener(listener)
        }
    }
    return enabled
}

/**
 * True when native cross-window blur (`FLAG_BLUR_BEHIND`) can be used on separate dialog windows:
 * Android 12+, `WindowManager.isCrossWindowBlurEnabled == true`, and battery saver off.
 */
@Composable
fun rememberCrossWindowBlurAvailable(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val crossWindowEnabled = rememberCrossWindowBlurEnabled()
    val powerSave = rememberIsPowerSaveMode()
    return crossWindowEnabled && !powerSave
}

/**
 * True when in-process `RenderEffect` / `Modifier.blur` can blur the app background content:
 * Android 12+ and battery saver off. Unlike [rememberCrossWindowBlurAvailable], this does not
 * depend on SurfaceFlinger cross-window blur support (`mBlurEnabled`).
 */
@Composable
fun rememberPopupBlurAvailable(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val powerSave = rememberIsPowerSaveMode()
    return !powerSave
}

/**
 * Adaptive scrim color for in-window overlays and [ModalBottomSheet]: lighter when blur is
 * active, darker when falling back to dim-only (pre-Android 12 or battery saver on).
 */
@Composable
fun popupScrimColor(): Color {
    val blurAvailable = rememberPopupBlurAvailable()
    val alpha = if (blurAvailable) {
        PopupBackdropDefaults.ScrimAlphaWithBlur
    } else {
        PopupBackdropDefaults.ScrimAlphaFallback
    }
    return Color.Black.copy(alpha = alpha)
}

/**
 * Root wrapper that provides [LocalPopupBlurController] and blurs (API 31+ when battery saver is
 * off) or dims (fallback) its content whenever a registered pop-up is open.
 */
@Composable
fun PopupBlurHost(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val controller = remember { PopupBlurController() }
    val blurAvailable = rememberPopupBlurAvailable()
    val blurActive = controller.hasActiveBlur
    val scrimActive = controller.hasActiveScrim

    val targetBlur = if (blurActive && blurAvailable) PopupBackdropDefaults.BlurRadius else 0.dp
    val targetScrimAlpha = when {
        !scrimActive -> 0f
        blurAvailable -> PopupBackdropDefaults.ScrimAlphaWithBlur
        else -> PopupBackdropDefaults.ScrimAlphaFallback
    }

    val blurRadius by animateDpAsState(
        targetValue = targetBlur,
        animationSpec = tween(durationMillis = PopupBackdropDefaults.AnimationDurationMs),
        label = "popup_backdrop_blur_radius",
    )
    val scrimAlpha by animateFloatAsState(
        targetValue = targetScrimAlpha,
        animationSpec = tween(durationMillis = PopupBackdropDefaults.AnimationDurationMs),
        label = "popup_backdrop_scrim_alpha",
    )

    CompositionLocalProvider(LocalPopupBlurController provides controller) {
        Box(modifier = modifier) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (blurRadius > 0.dp) {
                            Modifier.blur(
                                radius = blurRadius,
                                edgeTreatment = BlurredEdgeTreatment.Rectangle,
                            )
                        } else {
                            Modifier
                        }
                    ),
            ) {
                content()
            }
            if (scrimAlpha > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = scrimAlpha)),
                )
            }
        }
    }
}

/**
 * Registers the calling pop-up with the nearest [PopupBlurHost] while it remains in
 * composition. Set [drawScrim] to `true` for Compose `Popup`-based menus (`DropdownMenu`,
 * `ExposedDropdownMenu`) that do not draw their own dim scrim; set it to `false` for dialogs
 * and bottom sheets that already dim the screen themselves.
 */
@Composable
fun RegisterInWindowPopupBlur(drawScrim: Boolean = true) {
    val controller = LocalPopupBlurController.current ?: return
    val token = remember { Any() }
    DisposableEffect(controller, token, drawScrim) {
        controller.acquire(token, drawScrim = drawScrim)
        onDispose {
            controller.release(token)
        }
    }
}

private fun findDialogWindow(view: View): Window? {
    var parent: android.view.ViewParent? = view.parent
    while (parent != null) {
        if (parent is DialogWindowProvider) {
            return parent.window
        }
        parent = (parent as? View)?.parent
    }
    return null
}

/**
 * Applies native `FLAG_BLUR_BEHIND` with `blurBehindRadius` on the enclosing dialog window
 * when running on Android 12+ with cross-window blur enabled and battery saver off.
 *
 * When cross-window blur is disabled on the device (e.g., `mBlurEnabled=false`) but we are on
 * Android 12+ with battery saver off, falls back to registering with [PopupBlurHost] so the app
 * background content is blurred with `RenderEffect` (`Modifier.blur`) while the pop-up window
 * stays sharp.
 *
 * When blur is unavailable (pre-Android 12 or battery saver on), falls back to a darker
 * `dimAmount` and restores the window's prior attributes when disposed.
 *
 * Set [useWindowDim] to `false` when the host composable already draws its own dim scrim
 * (e.g. [ModalBottomSheet]) so the dim is not applied twice.
 */
@Composable
fun ApplyPopupWindowBlur(
    blurRadius: Dp = PopupBackdropDefaults.BlurRadius,
    dimAmountWhenBlur: Float = PopupBackdropDefaults.DimAmountWithBlur,
    dimAmountFallback: Float = PopupBackdropDefaults.DimAmountFallback,
    useWindowDim: Boolean = true,
) {
    val view = LocalView.current
    val crossWindowBlurAvailable = rememberCrossWindowBlurAvailable()
    val inWindowBlurAvailable = rememberPopupBlurAvailable()
    val blurRadiusPx = with(LocalDensity.current) { blurRadius.roundToPx() }

    // If cross-window blur is disabled on the device, use Modifier.blur via PopupBlurHost so
    // the background is still visibly blurred on Android 12+ devices.
    if (!crossWindowBlurAvailable && inWindowBlurAvailable) {
        RegisterInWindowPopupBlur(drawScrim = false)
    }

    DisposableEffect(
        view,
        crossWindowBlurAvailable,
        inWindowBlurAvailable,
        blurRadiusPx,
        dimAmountWhenBlur,
        dimAmountFallback,
        useWindowDim,
    ) {
        val window = findDialogWindow(view) ?: return@DisposableEffect onDispose {}
        val previousParams = WindowManager.LayoutParams().apply { copyFrom(window.attributes) }
        val params = WindowManager.LayoutParams().apply { copyFrom(window.attributes) }
        val anyBlurActive = crossWindowBlurAvailable || inWindowBlurAvailable

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && crossWindowBlurAvailable) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            params.blurBehindRadius = blurRadiusPx
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            params.blurBehindRadius = 0
        }

        if (useWindowDim) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_DIM_BEHIND
            params.dimAmount = if (anyBlurActive) dimAmountWhenBlur else dimAmountFallback
        } else {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
            params.dimAmount = 0f
        }
        window.attributes = params

        onDispose {
            try {
                window.attributes = previousParams
            } catch (_: Exception) {
                // Window already torn down (activity/dialog dismissed); attributes are gone with it.
            }
        }
    }
}

/**
 * Drop-in replacement for [AlertDialog] that applies [ApplyPopupWindowBlur] to its dialog window.
 */
@Composable
fun BlurredAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties(),
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            ApplyPopupWindowBlur()
            confirmButton()
        },
        modifier = modifier,
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = shape,
        containerColor = containerColor,
        iconContentColor = iconContentColor,
        titleContentColor = titleContentColor,
        textContentColor = textContentColor,
        tonalElevation = tonalElevation,
        properties = properties,
    )
}

/**
 * Drop-in replacement for [Dialog] that applies [ApplyPopupWindowBlur] to its dialog window.
 */
@Composable
fun BlurredDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = properties,
    ) {
        ApplyPopupWindowBlur()
        content()
    }
}

/**
 * Drop-in replacement for [ModalBottomSheet] that applies [ApplyPopupWindowBlur] to its sheet
 * window and uses [popupScrimColor] for the dim scrim (no double dimming).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlurredModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    shape: Shape = BottomSheetDefaults.ExpandedShape,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    contentColor: Color = contentColorFor(containerColor),
    tonalElevation: Dp = 0.dp,
    scrimColor: Color = popupScrimColor(),
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    contentWindowInsets: @Composable () -> WindowInsets = { BottomSheetDefaults.modalWindowInsets },
    properties: ModalBottomSheetProperties = ModalBottomSheetDefaults.properties,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        sheetMaxWidth = sheetMaxWidth,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        scrimColor = scrimColor,
        dragHandle = dragHandle,
        contentWindowInsets = contentWindowInsets,
        properties = properties,
    ) {
        ApplyPopupWindowBlur(useWindowDim = false)
        content()
    }
}

/**
 * Drop-in replacement for [DropdownMenu] that registers with [PopupBlurHost] while [expanded]
 * so the background app content is blurred (API 31+) or dimmed (fallback) while the menu stays
 * sharp in its own popup window.
 */
@Composable
fun BlurredDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    scrollState: ScrollState = rememberScrollState(),
    properties: PopupProperties = PopupProperties(focusable = true),
    shape: Shape = MenuDefaults.shape,
    containerColor: Color = MenuDefaults.containerColor,
    tonalElevation: Dp = MenuDefaults.TonalElevation,
    shadowElevation: Dp = MenuDefaults.ShadowElevation,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (expanded) {
        RegisterInWindowPopupBlur()
    }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        offset = offset,
        scrollState = scrollState,
        properties = properties,
        shape = shape,
        containerColor = containerColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border,
        content = content,
    )
}

/**
 * Drop-in replacement for [ExposedDropdownMenuBoxScope.ExposedDropdownMenu] that registers
 * with [PopupBlurHost] while [expanded] so the background is blurred or dimmed while the menu
 * stays sharp.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExposedDropdownMenuBoxScope.BlurredExposedDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    shape: Shape = MenuDefaults.shape,
    containerColor: Color = MenuDefaults.containerColor,
    tonalElevation: Dp = MenuDefaults.TonalElevation,
    shadowElevation: Dp = MenuDefaults.ShadowElevation,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (expanded) {
        RegisterInWindowPopupBlur()
    }
    this.ExposedDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        scrollState = scrollState,
        shape = shape,
        containerColor = containerColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border,
        content = content,
    )
}
