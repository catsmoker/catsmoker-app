package com.catsmoker.app.screens.gaming.crosshair

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.catsmoker.app.R
import com.catsmoker.app.format.ignoreFailure
import com.catsmoker.app.platform.display.DisplayMetricsProvider
import com.catsmoker.app.platform.notifications.CatsmokerNotifications
import com.catsmoker.app.screens.gaming.crosshair.CrosshairAssets
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The crosshair overlay, its reposition (move) mode, and the optional floating toolbox.
 *
 * ## Why dragging is a mode rather than a property
 *
 * The crosshair's whole job is to sit over a game the user is actively tapping, so the overlay window
 * normally carries [WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE] — every touch falls straight
 * through to the game. That flag is also exactly what makes the view undraggable, and it cannot simply
 * be dropped: a permanently touchable window parked in the middle of the screen would swallow the
 * taps aimed at whatever the crosshair is pointing at, which is the one place a shooter can least
 * afford to lose input.
 *
 * So the flag is toggled instead. Move mode ([ACTION_ENTER_MOVE_MODE]) clears it and the crosshair
 * becomes draggable; [ACTION_EXIT_MOVE_MODE] sets it again and the overlay goes back to being
 * invisible to touch. The user is never left holding a touch-stealing overlay by accident, because
 * every route out of move mode lives in the one floating toolbox, which is reachable wherever it was
 * dragged to:
 *
 *  - the toolbox's own **Done** button, which is shown in place of the normal controls while move
 *    mode is on,
 *  - the notification, whose action ends move mode,
 *  - turning the crosshair off entirely, which tears down both windows.
 *
 * ## Why there is one floating control surface and not two
 *
 * Repositioning used to get its own banner window pinned to the top of the screen, carrying an
 * instructional line plus **Center** and **Done**, while the toolbox floated separately with the
 * preset switch. Two floating surfaces for one feature: the banner could not be moved, so on a device
 * with a tall cutout or an immersive game it could sit somewhere useless, and the toolbox stayed
 * visible with controls that made no sense mid-drag. The toolbox now *is* the positioning interface —
 * it swaps its controls for Center and Done while move mode lasts, keeps its drag handle, and adds
 * no second window. When the user has the toolbox switched off it is shown anyway for the duration
 * of move mode, because otherwise the only way out of a touch-taking mode would be the shade.
 *
 * ## What this service does not do
 *
 * It draws. It holds no reference to any other application, opens no game file, reads no memory,
 * injects nothing, and produces no input events — the only touches it ever receives are the ones the
 * user aims at its own views while move mode or the toolbox is on. Everything it needs comes from
 * [CrosshairStyleStore] and [CrosshairImageLoader]; nothing arrives over the network, because the
 * collection ships in the APK.
 *
 * ## Position
 *
 * Kept as an offset from screen centre in [CrosshairPositionStore], and clamped to the display on the
 * way in as well as on the way out — a saved offset can be stale by the time it is read, because the
 * app's own Resolution Changer can have shrunk the panel in between. Screen size comes from
 * [DisplayMetricsProvider], the one owner of that question in this codebase; if it cannot read the
 * display the drag is left unclamped rather than clamped against an invented number.
 */
@AndroidEntryPoint
class CrosshairOverlayService : Service() {

    @Inject
    lateinit var positionStore: CrosshairPositionStore

    @Inject
    lateinit var styleStore: CrosshairStyleStore

    @Inject
    lateinit var imageLoader: CrosshairImageLoader

    @Inject
    lateinit var displayMetricsProvider: DisplayMetricsProvider

    @Inject
    lateinit var toolboxPositionStore: CrosshairToolboxPositionStore

    @Inject
    lateinit var markVisibility: CrosshairVisibility

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var markView: CrosshairOverlayView? = null
    private var overlayParams: WindowManager.LayoutParams? = null

    private var toolboxView: LinearLayout? = null
    private var toolboxParams: WindowManager.LayoutParams? = null

    /**
     * Where the toolbox may be dragged, or null when the display could not be read.
     *
     * Cached because clamping runs on every move event; re-read at the only moments the answer can
     * change — a drag starting, and a configuration change.
     */
    private var toolboxBounds: ToolboxPlacement.Bounds? = null

    private var isMoveMode = false
    private var style = CrosshairStyle()

    /** User's show/hide choice from the toolbox; the style itself is unaffected. */
    private var visible = true

    /** Slop below which a touch is a tap, not a drag — the platform's own threshold. */
    private var touchSlop = 0

    /**
     * Maximum offset from centre on each axis, or null when the display could not be read.
     *
     * Cached because [clampToDisplay] runs on every touch move; refreshed by [refreshDragBounds] at
     * the only points the answer can change.
     */
    private var dragBounds: Pair<Int, Int>? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        createNotificationChannel()
        // Suppression is owned by the app (the Library sets it while it is open); the service only
        // follows it, so hiding and restoring cannot depend on an intent arriving.
        serviceScope.launch {
            markVisibility.suppressed.collect {
                withContext(Dispatchers.Main) { applyMarkVisibility() }
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The draw-over-apps grant is checked before anything else: without it every window this
        // service adds is refused, so it would otherwise post a notification and a STARTED
        // broadcast for a crosshair that never appears.
        if (!android.provider.Settings.canDrawOverlays(this)) {
            sendBroadcast(Intent(ACTION_CROSSHAIR_SERVICE_STOPPED).setPackage(packageName))
            stopSelf()
            return START_NOT_STICKY
        }
        // Every path calls startForeground, including the mode and toolbox actions. Those arrive as
        // fresh onStartCommand calls on a service started with startForegroundService, and Android
        // kills a service that does not post its notification.
        try {
            startForeground(NOTIFICATION_ID, buildNotification())
            CatsmokerNotifications.attachOwner(this, "Crosshair")
        } catch (_: Exception) {
            // A refused foreground start (SecurityException, or a disallowed start on 12+): no
            // notification means no service, so report the stop and leave the switch off.
            sendBroadcast(Intent(ACTION_CROSSHAIR_SERVICE_STOPPED).setPackage(packageName))
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                // The notification's Stop button. onDestroy removes the window and reports
                // ACTION_CROSSHAIR_SERVICE_STOPPED, which is what clears the switch in the UI.
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_ENTER_MOVE_MODE -> {
                // Rebuilds the overlay if it is not up. Normally it is; this covers the service having
                // been restarted with a mode action as its first intent. A rebuild that fails means
                // there is no window to drag, so move mode is not entered — claiming it would take
                // the game's taps with nothing on screen to explain them.
                if (overlayView == null && !showOverlay()) return START_NOT_STICKY
                setMoveMode(true)
                return START_NOT_STICKY
            }

            ACTION_EXIT_MOVE_MODE -> {
                setMoveMode(false)
                return START_NOT_STICKY
            }

            ACTION_RESET_POSITION -> {
                positionStore.clear()
                applyStoredPosition()
                return START_NOT_STICKY
            }

            ACTION_SWITCH_PRESET -> {
                styleStore.switchPreset()
                applyActiveStyle()
                refreshToolboxPresetState()
                postNotification()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_VISIBLE -> {
                setVisible(!visible)
                return START_NOT_STICKY
            }

            ACTION_REFRESH_STYLE -> {
                applyActiveStyle()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_TOOLBOX -> {
                // While move mode is on the toolbox is the only exit, so the switch cannot take it
                // away; the user's preference is stored and takes effect when positioning ends.
                if (shouldShowToolbox) showToolbox() else hideToolbox()
                return START_NOT_STICKY
            }
        }

        style = styleStore.activeStyle()
        visible = styleStore.visible
        showOverlay()
        if (shouldShowToolbox) showToolbox()

        return START_NOT_STICKY
    }

    /**
     * Draws the mark or holds it invisible, from the two independent inputs that decide it.
     *
     * The user's own hide/show toggle ([visible]) and the Library's temporary hold
     * ([CrosshairVisibility.suppressed]) are deliberately separate: the Library must be able to take
     * the mark off the screen for as long as it is open without touching the setting the user chose,
     * so that closing it restores exactly what was there before.
     */
    private fun applyMarkVisibility() {
        val suppressed = markVisibility.suppressed.value
        markView?.visibility = if (visible && !suppressed) View.VISIBLE else View.INVISIBLE
    }

    /** Re-reads the active style and applies it: the single path for every style change. */
    private fun applyActiveStyle() {
        style = styleStore.activeStyle()
        visible = styleStore.visible
        markView?.apply(style, style.assetId?.let { imageLoader.load(it) })
        applyMarkVisibility()
        // The toolbox's own switch button is labelled with the live preset, so a change made from the
        // app (or from the notification) has to relabel it here rather than leave it naming the
        // preset that was active when the toolbox was built.
        refreshToolboxPresetState()
        refreshToolboxVisibleState()
    }

    private fun setVisible(show: Boolean) {
        visible = show
        styleStore.visible = show
        applyMarkVisibility()
        refreshToolboxVisibleState()
        postNotification()
    }

    /** @return true only when the mark's window is actually attached to the window manager. */
    private fun showOverlay(): Boolean {
        val manager = windowManager ?: run {
            stopSelf()
            return false
        }
        overlayView?.let { existing ->
            if (runCatching { manager.removeViewImmediate(existing) }.isFailure) {
                stopSelf()
                return false
            }
            overlayView = null
            markView = null
            overlayParams = null
        }

        val view = buildMark()
        refreshDragBounds()
        val stored = clampToDisplay(positionStore.offsetX, positionStore.offsetY)
        val markFlags = flagsFor(moveMode = isMoveMode)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            markFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            x = stored.first
            y = stored.second
            alpha = alphaFor(markFlags)
        }

        attachDragHandler(view)

        // `isRunning` and the broadcast are set from here rather than from onStartCommand so they
        // follow the window actually existing. addView can be refused — a revoked overlay permission
        // is the usual reason — and the UI switch must not claim a crosshair the user cannot see.
        if (runCatching { manager.addView(view, params) }.isSuccess) {
            overlayView = view
            overlayParams = params
            isRunning = true
            sendBroadcast(Intent(ACTION_CROSSHAIR_SERVICE_STARTED).setPackage(packageName))
            return true
        }
        isRunning = false
        sendBroadcast(Intent(ACTION_CROSSHAIR_SERVICE_STOPPED).setPackage(packageName))
        stopSelf()
        return false
    }

    /**
     * The window's content: a halo (visible only while dragging) around the mark.
     *
     * Built in code rather than inflated: it is two views with no text, and keeping it here means the
     * mark view always exists as the concrete type the style is applied to.
     */
    private fun buildMark(): View {
        val container = FrameLayout(this)
        val halo = View(this).apply {
            background = ContextCompat.getDrawable(this@CrosshairOverlayService, R.drawable.bg_crosshair_move_halo)
            visibility = if (isMoveMode) View.VISIBLE else View.INVISIBLE
        }
        container.addView(
            halo,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )
        val mark = CrosshairOverlayView(this).apply {
            apply(style, style.assetId?.let { imageLoader.load(it) })
            visibility = if (visible && !markVisibility.suppressed.value) View.VISIBLE else View.INVISIBLE
        }
        container.addView(
            mark,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        markView = mark
        halo.tag = HALO_TAG
        return container
    }

    /**
     * Window flags for a mode.
     *
     * `NOT_FOCUSABLE` is kept in both: the overlay must never take the IME or the back key from the
     * game. Only touchability changes — which is the whole of the difference between the two modes.
     */
    private fun flagsFor(moveMode: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        return if (moveMode) base else base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    }

    /**
     * Window alpha paired with [flagsFor].
     *
     * A `FLAG_NOT_TOUCHABLE` window left at the default alpha of 1.0 is clamped to 0.80 by
     * WindowManager, which logs a warning on every layout pass. Declaring the same 0.80 keeps the
     * mark's appearance explicit and the log quiet; move mode stays fully opaque.
     */
    private fun alphaFor(flags: Int): Float =
        if (flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0) NOT_TOUCHABLE_ALPHA else 1f

    private fun setMoveMode(enabled: Boolean) {
        if (isMoveMode == enabled) return
        val manager = windowManager
        val view = overlayView
        val params = overlayParams
        if (manager == null || view == null || params == null) {
            stopSelf()
            return
        }
        val updatedFlags = flagsFor(moveMode = enabled)
        val updated = WindowManager.LayoutParams().apply {
            copyFrom(params)
            flags = updatedFlags
            alpha = alphaFor(updatedFlags)
        }
        if (runCatching { manager.updateViewLayout(view, updated) }.isFailure) {
            // A failed exit may leave a touchable overlay over the game.
            stopSelf()
            return
        }
        overlayParams = updated
        isMoveMode = enabled
        view.findViewWithTag<View>(HALO_TAG)?.visibility =
            if (enabled) View.VISIBLE else View.INVISIBLE

        // The toolbox is the positioning interface now: it swaps to Center/Done for the duration of
        // the mode and returns to the normal controls afterwards. Showing it here (rather than in a
        // second window) is what keeps one floating control surface on screen at any moment.
        if (enabled) showToolbox() else if (!shouldShowToolbox) hideToolbox()
        renderToolbox()

        // The notification's action is the backstop exit from move mode, so it has to track the mode.
        postNotification()

        isInMoveMode = enabled
        sendBroadcast(
            Intent(ACTION_CROSSHAIR_MOVE_MODE_CHANGED)
                .setPackage(packageName)
                .putExtra(EXTRA_MOVE_MODE, enabled)
        )
    }

    private fun attachDragHandler(view: View) {
        // Offsets are relative to centre, so the drag tracks the params directly rather than
        // recomputing an absolute position from raw coordinates.
        var startRawX = 0f
        var startRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        view.setOnTouchListener { _, event ->
            val params = overlayParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Bounds are resolved per drag, not per move event, and a rotation or a resolution
                    // change between drags is picked up here.
                    refreshDragBounds()
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) moved = true
                    if (moved) {
                        val (x, y) = clampToDisplay(startX + dx.roundToInt(), startY + dy.roundToInt())
                        params.x = x
                        params.y = y
                        ignoreFailure { windowManager?.updateViewLayout(view, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // Persisted on release rather than on every move event, so a drag is one write.
                    if (moved) {
                        positionStore.save(params.x, params.y)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        // A touch that never passed the slop is a tap, not a drag. Nothing is bound to
                        // it, but it is still dispatched so the view reports the click to accessibility
                        // services rather than swallowing it.
                        view.performClick()
                    }
                    true
                }

                else -> false
            }
        }
    }

    /**
     * Holds an offset inside the display, keeping the crosshair's centre on-screen.
     *
     * The limit is half the screen because the window is centre-gravity: an offset of half the width
     * puts the crosshair's own centre exactly on the edge. A margin is subtracted so the mark stays
     * grabbable rather than sitting half off the panel — a crosshair dragged fully into the corner is
     * one the user cannot pick up again.
     *
     * A null [dragBounds] means the display could not be read, and the offset is returned untouched:
     * [DisplayMetricsProvider] reports that honestly instead of inventing a size, and clamping against
     * a made-up number would move the crosshair somewhere the user did not put it.
     */
    private fun clampToDisplay(x: Int, y: Int): Pair<Int, Int> {
        val bounds = dragBounds ?: return x to y
        return x.coerceIn(-bounds.first, bounds.first) to y.coerceIn(-bounds.second, bounds.second)
    }

    /**
     * Re-reads the display and caches the maximum offset on each axis.
     *
     * Called when a drag starts and when the configuration changes, which are the only moments the
     * answer can differ — including a `wm size` change made by this app's own Resolution Changer.
     */
    private fun refreshDragBounds() {
        val snapshot = displayMetricsProvider.current()
        dragBounds = if (!snapshot.isValid) {
            null
        } else {
            val margin = (MOVE_EDGE_MARGIN_DP * resources.displayMetrics.density).roundToInt()
            (snapshot.widthPixels / 2 - margin).coerceAtLeast(0) to
                (snapshot.heightPixels / 2 - margin).coerceAtLeast(0)
        }
    }

    /**
     * Re-clamps the crosshair after a rotation or resolution change.
     *
     * An offset saved in portrait can be outside a landscape screen's shorter axis, which would leave
     * the crosshair off the panel — and in move mode, un-grabbable. The stored value is deliberately
     * left alone: this moves the crosshair on screen without overwriting where the user put it, so
     * rotating back restores their position instead of having flattened it to the edge.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshDragBounds()
        val view = overlayView ?: return
        val params = overlayParams ?: return
        val (x, y) = clampToDisplay(params.x, params.y)
        if (x != params.x || y != params.y) {
            params.x = x
            params.y = y
            ignoreFailure { windowManager?.updateViewLayout(view, params) }
        }
        // The toolbox is a second, independently positioned window: rotating can leave it past the
        // shorter edge, where it would be unreachable and take the Done control with it.
        clampToolboxToDisplay()
    }

    /** Folds the toolbox back inside the display after a rotation or resolution change. */
    private fun clampToolboxToDisplay() {
        val view = toolboxView ?: return
        val params = toolboxParams ?: return
        refreshToolboxBounds()
        val bounds = toolboxBounds ?: return
        val (x, y) = bounds.clamp(params.x, params.y)
        if (x != params.x || y != params.y) {
            params.x = x
            params.y = y
            ignoreFailure { windowManager?.updateViewLayout(view, params) }
        }
    }

    /**
     * Moves the overlay to the stored offset.
     *
     * Clamped on read as well as on drag: the offset may have been saved at a resolution the app's own
     * Resolution Changer has since replaced, so a value that was on-screen when written can be off it
     * now.
     */
    private fun applyStoredPosition() {
        val view = overlayView ?: return
        val params = overlayParams ?: return
        // Bounds are re-read here because this path is reached from a re-centre, with no preceding
        // drag to have refreshed them.
        refreshDragBounds()
        val (x, y) = clampToDisplay(positionStore.offsetX, positionStore.offsetY)
        params.x = x
        params.y = y
        ignoreFailure { windowManager?.updateViewLayout(view, params) }
    }

    // ---- floating toolbox ------------------------------------------------------------------

    /**
     * Whether the toolbox belongs on screen right now: the user's preference, or positioning mode.
     *
     * Positioning is not a preference, it is a state that has exactly one exit — the toolbox — so the
     * toolbox is shown for its duration even when it is switched off, and the switch's stored value is
     * left untouched so it comes back in whatever state the user chose.
     */
    private val shouldShowToolbox: Boolean get() = styleStore.toolboxEnabled || isMoveMode

    /**
     * The single floating control surface, off by default.
     *
     * It exists because the crosshair's whole use case is "the game is open", and leaving the game to
     * change a preset or move the mark means leaving the match. It is deliberately tiny, sits where
     * the user drags it, is dismissible from the notification and the settings card, and each of its
     * buttons maps to an action that is also available elsewhere — it is a shortcut, not a second
     * settings surface. It never shows an advertisement and covers no part of the screen except its
     * own buttons.
     *
     * Two modes, one window. Normally it carries show/hide, preset switch, position and stop; while
     * the crosshair is being positioned it carries **Center** and **Done** instead, which is what the
     * separate positioning banner used to do from a second window that could not be moved.
     */
    private fun showToolbox() {
        if (toolboxView != null) {
            renderToolbox()
            return
        }
        val manager = windowManager ?: return

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = TOOLBOX_CORNER_DP * resources.displayMetrics.density
                setColor(Color.argb(0xCC, 0x18, 0x18, 0x18))
                setStroke((1 * resources.displayMetrics.density).roundToInt(), Color.argb(0x66, 0xFF, 0xFF, 0xFF))
            }
            setPadding(4.dp, 4.dp, 4.dp, 4.dp)
        }

        refreshToolboxBounds()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Touchable and never focusable; it must not take the game's back key either.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // The stored position when there is one, else the default corner — clamped either way,
            // because the panel may have been resized since it was written.
            val storedX = if (toolboxPositionStore.hasPosition) toolboxPositionStore.x else defaultToolboxX()
            val storedY = if (toolboxPositionStore.hasPosition) toolboxPositionStore.y else defaultToolboxY()
            val (x, y) = toolboxBounds?.clamp(storedX, storedY) ?: (storedX to storedY)
            this.x = x
            this.y = y
        }

        if (runCatching { manager.addView(row, params) }.isFailure) {
            // The window was refused (revoked overlay grant, OEM window limit). Leave the toolbox
            // unattached instead of pretending it is on screen, and say so in the log: the
            // preference stays set so the next successful start shows it.
            android.util.Log.w(TAG, "Crosshair toolbox window was refused")
            return
        }
        toolboxView = row
        toolboxParams = params
        renderToolbox()
        // The view has no size before it is attached, so the first clamp uses the display alone. A
        // measured re-clamp right after keeps a toolbox wider than its stored offset inside the panel.
        row.post { if (toolboxView === row) applyStoredToolboxPosition() }
    }

    /**
     * Rebuilds the toolbox's buttons for the current mode, in place.
     *
     * The window itself is never recreated: recreating it on every mode change would reset the
     * position the user just set and could briefly leave two windows on screen. Removing the children
     * keeps one window, one set of params and one drag handler.
     */
    private fun renderToolbox() {
        val row = toolboxView ?: return
        row.removeAllViews()
        row.addView(toolboxHandle())

        if (isMoveMode) {
            // Positioning: the two controls the banner used to carry, and nothing that could change
            // the mark under the user's finger while they are placing it.
            row.addView(
                toolboxButton(R.drawable.ic_center_focus, R.string.crosshair_move_recenter) {
                    positionStore.clear()
                    applyStoredPosition()
                }
            )
            row.addView(
                toolboxButton(R.drawable.ic_check, R.string.gt_crosshair_done) {
                    setMoveMode(false)
                }
            )
        } else {
            val toggle = toolboxButton(R.drawable.ic_visibility, R.string.gt_crosshair_toolbox_hide) {
                setVisible(!visible)
            }
            toggle.tag = TOOLBOX_VISIBLE_TAG
            val swap = toolboxButton(R.drawable.ic_swap, R.string.gt_crosshair_preset_switch) {
                styleStore.switchPreset()
                applyActiveStyle()
                refreshToolboxPresetState()
                postNotification()
            }
            swap.tag = TOOLBOX_PRESET_TAG
            row.addView(toggle)
            row.addView(swap)
            // Move was previously only reachable by opening the app or the notification; the toolbox
            // is exactly where a user notices the mark is off centre.
            row.addView(
                toolboxButton(R.drawable.ic_open_with, R.string.gt_crosshair_move_btn) {
                    setMoveMode(true)
                }
            )
            row.addView(toolboxButton(R.drawable.ic_close, R.string.notification_stop) { stopSelf() })
        }
        refreshToolboxVisibleState()
        refreshToolboxPresetState()
    }

    /**
     * The drag handle: the only part of the toolbox that moves the window.
     *
     * Dragging used to be attached to the whole row, which made every button a potential drag start —
     * the row had to forward touches to its children and only the padding between buttons responded.
     * A dedicated handle makes the two gestures impossible to confuse: a button press is always a
     * press, and a drag always starts on the grip.
     */
    private fun toolboxHandle(): View = ImageView(this).apply {
        setImageResource(R.drawable.ic_drag_handle)
        contentDescription = getString(R.string.gt_crosshair_toolbox_handle)
        val side = (TOOLBOX_BUTTON_DP * resources.displayMetrics.density).roundToInt()
        layoutParams = LinearLayout.LayoutParams(side, side).apply {
            marginStart = (2 * resources.displayMetrics.density).roundToInt()
            marginEnd = (4 * resources.displayMetrics.density).roundToInt()
        }
        setPadding(
            (6 * resources.displayMetrics.density).roundToInt(),
            (6 * resources.displayMetrics.density).roundToInt(),
            (6 * resources.displayMetrics.density).roundToInt(),
            (6 * resources.displayMetrics.density).roundToInt()
        )
        attachToolboxDrag(this)
    }

    private fun toolboxButton(icon: Int, description: Int, onClick: () -> Unit): ImageView =
        ImageView(this).apply {
            setImageResource(icon)
            contentDescription = getString(description)
            setColorFilter(Color.WHITE)
            val side = (TOOLBOX_BUTTON_DP * resources.displayMetrics.density).roundToInt()
            layoutParams = LinearLayout.LayoutParams(side, side).apply {
                marginStart = (2 * resources.displayMetrics.density).roundToInt()
                marginEnd = (2 * resources.displayMetrics.density).roundToInt()
            }
            setPadding(
                (6 * resources.displayMetrics.density).roundToInt(),
                (6 * resources.displayMetrics.density).roundToInt(),
                (6 * resources.displayMetrics.density).roundToInt(),
                (6 * resources.displayMetrics.density).roundToInt()
            )
            setOnClickListener { onClick() }
        }

    /**
     * Drags the toolbox window from [handle], and only from there.
     *
     * The position is clamped on every move event against [toolboxBounds], so the toolbox cannot be
     * carried under a system bar, into a cutout, or off the panel where it would be unreachable. It is
     * persisted on release rather than per move event, so a drag is one write.
     *
     * The crosshair's own position is a different store and a different window: nothing here touches
     * [positionStore], so moving the toolbox can never move the mark.
     */
    private fun attachToolboxDrag(handle: View) {
        var startRawX = 0f
        var startRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        handle.setOnTouchListener { _, event ->
            val params = toolboxParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Bounds are resolved per drag: a rotation or a resolution change between drags is
                    // only observable here.
                    refreshToolboxBounds()
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    if (!moved && (abs(dx) > touchSlop || abs(dy) > touchSlop)) moved = true
                    if (moved) {
                        val (x, y) = toolboxBounds?.clamp(
                            (startX + dx).roundToInt(),
                            (startY + dy).roundToInt()
                        ) ?: ((startX + dx).roundToInt() to (startY + dy).roundToInt())
                        params.x = x
                        params.y = y
                        ignoreFailure { windowManager?.updateViewLayout(toolboxView, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        // Persisted on release rather than on every move event, so a drag is one write.
                        toolboxPositionStore.save(params.x, params.y)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        // A tap on the grip that never passed the slop does nothing, but it is still
                        // dispatched so accessibility services receive an event for it.
                        handle.performClick()
                    }
                    true
                }

                else -> false
            }
        }
    }

    /**
     * Moves the toolbox to its stored position, clamped to what is reachable now.
     *
     * Reachable on read as well as on drag: a position saved in landscape can be past the right edge
     * in portrait, and the toolbox would then be invisible with no way to bring it back.
     */
    private fun applyStoredToolboxPosition() {
        val view = toolboxView ?: return
        val params = toolboxParams ?: return
        refreshToolboxBounds()
        val bounds = toolboxBounds ?: return
        val storedX = if (toolboxPositionStore.hasPosition) toolboxPositionStore.x else defaultToolboxX()
        val storedY = if (toolboxPositionStore.hasPosition) toolboxPositionStore.y else defaultToolboxY()
        val (x, y) = bounds.clamp(storedX, storedY)
        params.x = x
        params.y = y
        ignoreFailure { windowManager?.updateViewLayout(view, params) }
    }

    /**
     * Re-reads the display and the system insets, and caches the toolbox's travel range.
     *
     * Nothing is cached when the display cannot be read: a clamp against an invented size would put
     * the toolbox somewhere the user did not drag it, and [ToolboxPlacement] answers `null` rather
     * than a guess.
     */
    private fun refreshToolboxBounds() {
        val area = safeArea()
        val view = toolboxView
        val width = view?.width?.takeIf { it > 0 } ?: 0
        val height = view?.height?.takeIf { it > 0 } ?: 0
        toolboxBounds = if (area == null) {
            null
        } else {
            val margin = (TOOLBOX_EDGE_MARGIN_DP * resources.displayMetrics.density).roundToInt()
            ToolboxPlacement.bounds(area, width, height, margin)
        }
    }

    /**
     * The panel minus system bars and cutouts, or null when the display could not be read.
     *
     * Window metrics are asked first because they report the insets; a context that refuses the call
     * (a bare service context on some versions) falls back to the app's single display reader with no
     * insets, which still keeps the toolbox inside the panel thanks to the margin.
     */
    private fun safeArea(): ToolboxPlacement.SafeArea? {
        val display = displayMetricsProvider.current()
        if (!display.isValid) return null
        var left = 0
        var top = 0
        var right = 0
        var bottom = 0
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            runCatching {
                val metrics = windowManager?.currentWindowMetrics ?: return@runCatching
                val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                    android.view.WindowInsets.Type.systemBars() or
                        android.view.WindowInsets.Type.displayCutout()
                )
                left = insets.left
                top = insets.top
                right = insets.right
                bottom = insets.bottom
            }
        }
        return ToolboxPlacement.SafeArea(
            widthPixels = display.widthPixels,
            heightPixels = display.heightPixels,
            insetLeft = left,
            insetTop = top,
            insetRight = right,
            insetBottom = bottom
        )
    }

    private fun defaultToolboxX(): Int = (16 * resources.displayMetrics.density).roundToInt()

    private fun defaultToolboxY(): Int = TOOLBOX_TOP_MARGIN_DP.toInt().dp

    private fun refreshToolboxVisibleState() {
        val toggle = toolboxView?.findViewWithTag<ImageView>(TOOLBOX_VISIBLE_TAG) ?: return
        toggle.setImageResource(if (visible) R.drawable.ic_visibility else R.drawable.ic_visibility_off)
        toggle.contentDescription =
            getString(if (visible) R.string.gt_crosshair_toolbox_hide else R.string.gt_crosshair_toolbox_show)
    }

    /** Which of the two presets is live is otherwise invisible from inside a game. */
    private fun refreshToolboxPresetState() {
        val preset = if (styleStore.presets().secondaryActive) "B" else "A"
        toolboxView?.findViewWithTag<ImageView>(TOOLBOX_PRESET_TAG)?.contentDescription =
            getString(R.string.gt_crosshair_preset_switch_current, preset)
    }

    private fun hideToolbox() {
        toolboxView?.let { view ->
            ignoreFailure { windowManager?.removeView(view) }
            toolboxView = null
            toolboxParams = null
        }
    }

    // ---- notification ----------------------------------------------------------------------

    private fun postNotification() {
        ignoreFailure { getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification()) }
    }

    /**
     * The notification, which doubles as the backstop exit from move mode and the stop control.
     *
     * While move mode is on the overlay is taking touches, so the notification carries a "Done moving"
     * action that ends it — reachable even if the banner is not (a window the system declined to add,
     * an immersive game the user has to swipe the shade over).
     *
     * It is an action button rather than the notification's content intent deliberately: a content
     * intent that starts a service is what `LaunchActivityFromNotification` warns about, and an
     * explicit button is also the clearer affordance for "stop taking my taps".
     */
    private fun buildNotification(): android.app.Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(
                when {
                    isMoveMode -> getString(R.string.gt_svc_cross_moving)
                    !visible -> getString(R.string.gt_svc_cross_hidden)
                    else -> getString(R.string.gt_svc_cross_active)
                }
            )
            .setSmallIcon(R.drawable.ic_stat_name)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setGroup(CatsmokerNotifications.GROUP_KEY)

        // getForegroundService, not getService: from API 26 a service started from a notification
        // action must call startForeground, and onStartCommand does that on every path.
        builder.addAction(
            R.drawable.ic_action_name,
            getString(R.string.notification_stop),
            servicePendingIntent(REQUEST_STOP_SERVICE, ACTION_STOP_SERVICE)
        )

        if (isMoveMode) {
            builder.setContentText(getString(R.string.gt_svc_cross_taking))
            builder.addAction(
                R.drawable.ic_action_name,
                getString(R.string.gt_svc_cross_done),
                servicePendingIntent(REQUEST_EXIT_MOVE_MODE, ACTION_EXIT_MOVE_MODE)
            )
        } else {
            builder.addAction(
                R.drawable.ic_action_name,
                getString(R.string.gt_crosshair_move_btn),
                servicePendingIntent(REQUEST_ENTER_MOVE_MODE, ACTION_ENTER_MOVE_MODE)
            )
        }
        // Preset switching from the shade: the one control a user reaches for mid-match.
        builder.addAction(
            R.drawable.ic_action_name,
            getString(R.string.gt_crosshair_preset_switch),
            servicePendingIntent(REQUEST_SWITCH_PRESET, ACTION_SWITCH_PRESET)
        )
        builder.addAction(
            R.drawable.ic_action_name,
            getString(R.string.crosshair_move_recenter),
            servicePendingIntent(REQUEST_RESET_POSITION, ACTION_RESET_POSITION)
        )
        return builder.build()
    }

    private fun servicePendingIntent(requestCode: Int, action: String): PendingIntent =
        PendingIntent.getForegroundService(
            this,
            requestCode,
            Intent(this, CrosshairOverlayService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    override fun onDestroy() {
        serviceScope.cancel()
        CatsmokerNotifications.detachOwner(this, "Crosshair")
        hideToolbox()
        overlayView?.let { ignoreFailure { windowManager?.removeView(it) } }
        overlayView = null
        markView = null
        overlayParams = null
        isMoveMode = false
        isInMoveMode = false
        isRunning = false
        sendBroadcast(Intent(ACTION_CROSSHAIR_SERVICE_STOPPED).setPackage(packageName))
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        CatsmokerNotifications.ensureGroup(nm)
        nm.createNotificationChannel(
            CatsmokerNotifications.channel(
                CHANNEL_ID,
                getString(R.string.gt_svc_cross_channel),
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private val Int.dp: Int get() = (this * resources.displayMetrics.density).roundToInt()

    companion object {
        private const val TAG = "CrosshairOverlay"

        /** Alpha for a window that passes touches through; matches the cap WindowManager applies. */
        private const val NOT_TOUCHABLE_ALPHA = 0.8f

        @Volatile
        var isRunning = false

        /** Whether the overlay is currently taking touches. Mirrored to the UI so the switch can say so. */
        @Volatile
        var isInMoveMode = false

        const val ACTION_CROSSHAIR_SERVICE_STARTED = "com.catsmoker.app.CROSSHAIR_STARTED"
        const val ACTION_CROSSHAIR_SERVICE_STOPPED = "com.catsmoker.app.CROSSHAIR_STOPPED"
        const val ACTION_CROSSHAIR_MOVE_MODE_CHANGED = "com.catsmoker.app.CROSSHAIR_MOVE_MODE_CHANGED"

        const val ACTION_ENTER_MOVE_MODE = "com.catsmoker.app.CROSSHAIR_ENTER_MOVE_MODE"
        const val ACTION_EXIT_MOVE_MODE = "com.catsmoker.app.CROSSHAIR_EXIT_MOVE_MODE"
        const val ACTION_RESET_POSITION = "com.catsmoker.app.CROSSHAIR_RESET_POSITION"

        /** Ends the service from the notification's Stop action; onDestroy does the real teardown. */
        const val ACTION_STOP_SERVICE = "com.catsmoker.app.CROSSHAIR_STOP_SERVICE"

        /** Re-reads the stored style; sent after the user edits it while the overlay is up. */
        const val ACTION_REFRESH_STYLE = "com.catsmoker.app.CROSSHAIR_REFRESH_STYLE"

        /** Swaps the primary and secondary presets. Only ever sent from an explicit user action. */
        const val ACTION_SWITCH_PRESET = "com.catsmoker.app.CROSSHAIR_SWITCH_PRESET"

        /** Hides or shows the mark without stopping the service. */
        const val ACTION_TOGGLE_VISIBLE = "com.catsmoker.app.CROSSHAIR_TOGGLE_VISIBLE"

        /** Adds or removes the floating toolbox to match the stored preference. */
        const val ACTION_TOGGLE_TOOLBOX = "com.catsmoker.app.CROSSHAIR_TOGGLE_TOOLBOX"

        const val EXTRA_MOVE_MODE = "move_mode"

        /** Keeps a dragged crosshair grabbable instead of letting it sit half off the panel. */
        private const val MOVE_EDGE_MARGIN_DP = 24f

        /** Keeps the toolbox clear of the physical edge, where a rounded corner could clip it. */
        private const val TOOLBOX_EDGE_MARGIN_DP = 8f
        private const val TOOLBOX_TOP_MARGIN_DP = 120f
        private const val TOOLBOX_CORNER_DP = 20f
        private const val TOOLBOX_BUTTON_DP = 36

        private const val HALO_TAG = "crosshair_halo"
        private const val TOOLBOX_VISIBLE_TAG = "crosshair_toolbox_visible"
        private const val TOOLBOX_PRESET_TAG = "crosshair_toolbox_preset"

        private const val CHANNEL_ID = "crosshair_channel"
        // Was 102, colliding with Gaming Mode's foreground ID: NotificationManager.notify()
        // addresses by ID app-wide, so equal IDs let one service's re-post replace the other's
        // notification. 107 is free (101/102/103/105/104/106 taken, 4201/4301 taken).
        private const val NOTIFICATION_ID = 107
        private const val REQUEST_ENTER_MOVE_MODE = 1020
        private const val REQUEST_EXIT_MOVE_MODE = 1021
        private const val REQUEST_STOP_SERVICE = 1022
        private const val REQUEST_RESET_POSITION = 1023
        private const val REQUEST_SWITCH_PRESET = 1024
    }
}
