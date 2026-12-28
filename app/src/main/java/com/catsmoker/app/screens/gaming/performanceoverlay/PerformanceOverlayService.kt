package com.catsmoker.app.screens.gaming.performanceoverlay

import com.catsmoker.app.R

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.catsmoker.app.platform.display.DisplayMetricsProvider
import com.catsmoker.app.platform.notifications.CatsmokerNotifications
import com.catsmoker.app.system.MainActivity
import com.catsmoker.app.telemetry.MetricsEngine
import com.catsmoker.app.telemetry.model.FpsSource
import com.catsmoker.app.telemetry.model.MetricReadStatus
import com.catsmoker.app.telemetry.model.MetricsState
import dagger.hilt.android.AndroidEntryPoint
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.catsmoker.app.format.ignoreFailure

/**
 * The performance readout window, and its reposition (move) mode.
 *
 * The window is `FLAG_NOT_TOUCHABLE` outside move mode so taps in its area still reach the game,
 * which is why dragging is a mode rather than a permanent property — the crosshair service's
 * reasoning, and its mechanics, apply here verbatim. Move mode toggles only the touchability flag
 * and shows an outline; exits are the in-app button and the notification's Done action, so a
 * dragged panel can always be released even mid-game.
 *
 * The position is absolute from the top-left corner in [PerformanceOverlayPositionStore], and is
 * clamped to the display on the way in as well as on the way out — a stored value can be stale by
 * the time it is read, because the app's own Resolution Changer can have shrunk the panel between
 * drags. Screen size comes from [DisplayMetricsProvider], the one owner of that question in this
 * codebase; if it cannot read the display, or the view has not been measured, the drag is left
 * unclamped rather than clamped against an invented number.
 */
@AndroidEntryPoint
class PerformanceOverlayService : Service() {

    @Inject
    lateinit var metricsEngine: MetricsEngine

    @Inject
    lateinit var positionStore: PerformanceOverlayPositionStore

    @Inject
    lateinit var displayMetricsProvider: DisplayMetricsProvider

    private var windowManager: WindowManager? = null
    /** The live row per metric, rebuilt whenever the window or the selection changes. */
    /**
     * The window's one view: the whole readout, drawn in a single pass.
     *
     * It replaced a `TextView` per metric, which could not align a column and cost a layout pass per
     * line on every state emission. Kept nullable because the quick-toggle removes the window and
     * leaves the service (and the engine) running.
     */
    private var canvas: OverlayCanvasView? = null

    private val metricPrefs by lazy { OverlayMetricPrefs(this) }
    private val appearancePrefs by lazy { OverlayAppearancePrefs(this) }
    private var appearance = OverlayAppearance()

    /**
     * The user's own selection, read on every rebuild.
     *
     * A getter rather than a cached field: the selector writes the preference and pokes the service,
     * and a stale copy here would keep the old set until the next restart.
     */
    private val enabledMetrics: Set<OverlayMetric> get() = metricPrefs.enabled()

    /** FPS and frame-time history for the Advanced style, bounded by the configured duration. */
    private val fpsHistory = ArrayDeque<Float>()
    private val frameTimeHistory = ArrayDeque<Float>()

    private var overlayView: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())
    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

    private var isMoveMode = false

    /** Slop below which a touch is a tap, not a drag — the platform's own threshold. */
    private var touchSlop = 0

    /**
     * The legal travel range for the window, or null when the display or the view size could not be
     * read. Cached because [clampToDisplay] runs on every move event; refreshed by
     * [refreshDragBounds] at the only points the answer can change.
     */
    private var dragBounds: OverlayPosition.Bounds? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The draw-over-apps grant is checked before startForeground and before any window work:
        // with it revoked, a move-mode or toggle action would otherwise post a notification and
        // report a readout that cannot be drawn. The persisted "was running" flag is cleared so
        // the boot receiver does not resurrect a service that can only fail.
        if (!android.provider.Settings.canDrawOverlays(this)) {
            prefs.edit { putBoolean(KEY_WAS_RUNNING, false) }
            sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
            stopSelf()
            return START_NOT_STICKY
        }
        // Every path calls startForeground, including the mode actions. Those arrive as fresh
        // onStartCommand calls on a service started with startForegroundService, and Android kills a
        // service that does not post its notification — so entering move mode must not skip it.
        try {
            startForeground(NOTIFICATION_ID, buildNotification())
            CatsmokerNotifications.attachOwner(this, "PerfOverlay")
        } catch (_: Exception) {
            // Refused foreground start: no notification, so no service. Report the stop and drop
            // the persisted flag instead of leaving the switch claiming a live readout.
            prefs.edit { putBoolean(KEY_WAS_RUNNING, false) }
            sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
            stopSelf()
            return START_NOT_STICKY
        }

        // Move mode is delivered as an action on the running service rather than a fresh start, so
        // a toggle must not rebuild the overlay and lose the position mid-drag.
        when (intent?.action) {
            ACTION_STOP -> {
                // The notification's Stop action. onDestroy removes the window, stops the metrics
                // engine, and reports ACTION_SERVICE_STOPPED — the same teardown the in-app
                // switch's stopService gets. Handled before the rest so it can never re-show the
                // overlay.
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_ENTER_MOVE_MODE -> {
                // Re-shows a hidden window (there is nothing to drag otherwise), or runs the full
                // start when this action was the first intent, so move mode can never be on with
                // nothing on screen or a frozen readout.
                if (!isRunning) startOverlay()
                if (isRunning && showOverlay()) setMoveMode(true)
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

            ACTION_REFRESH_METRICS -> {
                // Only the row list changes: the service, the engine and the window stay as they
                // are, so switching a metric on does not restart the readout or lose its position.
                refreshRows()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE -> {
                // The notification's quick-toggle: hide the window but keep the service (and the
                // metrics engine) alive, or bring it back. Deliberately not a stop — a gamer hiding
                // the readout mid-match wants it one tap away, not a cold start away. The
                // notification is rebuilt so the action's label follows the new state.
                if (overlayView != null) {
                    // Leaving move mode first: hiding the window while "moving" would leave the
                    // mode claiming to take taps for a window that is no longer there.
                    if (setMoveMode(false)) hideOverlay()
                } else if (!isRunning) {
                    startOverlay()
                } else if (!showOverlay()) {
                    // The window was refused: the notification must not be re-posted as if the
                    // readout were back on screen.
                    return START_NOT_STICKY
                }
                getSystemService(NotificationManager::class.java)?.let { manager ->
                    try {
                        manager.notify(NOTIFICATION_ID, buildNotification())
                    } catch (_: SecurityException) {
                        // POST_NOTIFICATIONS withdrawn mid-session; the overlay keeps its state.
                    }
                }
                return START_NOT_STICKY
            }
        }

        startOverlay()
        return START_NOT_STICKY
    }

    /**
     * The full start sequence: window, metrics engine, collector, and the persisted on-flag the
     * boot receiver reads. Split out so the move-mode action can bring a cold service to a fully
     * working state instead of a windowless or frozen one.
     */
    private fun startOverlay() {
        if (isRunning || !showOverlay()) return
        metricsEngine.acquire(this)
        startUpdating()
        isRunning = true
        // Remember that the overlay was deliberately on, so the boot receiver can bring it back
        // after a reboot or an app update. Cleared in onDestroy — the one teardown every stop
        // path funnels through.
        prefs.edit { putBoolean(KEY_WAS_RUNNING, true) }
        sendBroadcast(Intent(ACTION_SERVICE_STARTED).setPackage(packageName))
    }

    private fun showOverlay(): Boolean {
        if (overlayView != null) return true
        val manager = windowManager ?: run {
            stopSelf()
            return false
        }
        // No parent exists: the view is attached to the WindowManager, not a ViewGroup.
        appearance = appearancePrefs.read()
        val view = overlayCanvas(this, appearance)
        // Keep the readout inside the display: a WRAP_CONTENT window has no other limit, and one
        // long reason used to push the value columns off the right edge of the screen.
        view.maxWidthPx = usableWidthPx(maxOf(positionStore.x, 0))
        // The content decides the window: when a value appears, a metric is switched on or the text
        // size changes, the view reports the size it now needs and the window is laid out again. This
        // is the difference between a background that fits its rows and one that keeps the width of
        // whatever was measured first.
        view.onLayoutInvalidated = { relayout() }
        val initialFlags = flagsFor(moveMode = isMoveMode, touchable = metricPrefs.enabled().isEmpty())
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            initialFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = positionStore.x
            y = positionStore.y
            alpha = alphaFor(initialFlags)
        }
        // addView can throw (a revoked draw-over-apps grant, a window-type refusal); the window is
        // only recorded once it is actually attached, so the toggle's label never lies about it.
        if (runCatching { manager.addView(view, params) }.isFailure) {
            stopSelf()
            return false
        }
        canvas = view
        overlayView = view
        overlayParams = params
        attachDragHandler(view)
        // Clamping needs the measured window size.
        view.post { if (overlayView === view) applyStoredPosition() }
        return true
    }

    /** The quick-toggle's other half: window gone, service and metrics still running. */
    private fun hideOverlay() {
        overlayView?.let { view ->
            ignoreFailure { windowManager?.removeView(view) }
        }
        overlayView = null
        overlayParams = null
        canvas = null
    }

    /**
     * Applies the appearance and the row list to the window.
     *
     * Called when the window is built and whenever the user changes a metric or an appearance
     * setting: it never touches the metrics engine, so restyling the overlay cannot reset the frame
     * counters or the 1 %-low window.
     */
    private fun applyAppearance() {
        val view = canvas ?: return
        appearance = appearancePrefs.read()
        val appearanceChanged = view.appearance != appearance
        view.appearance = appearance
        trimHistories()
        if (appearanceChanged) {
            // requestLayout() alone is not enough for a WRAP_CONTENT window: the system keeps the size
            // it last measured, so switching from Compact to an OSD style drew the wider columns
            // inside the old window and clipped every value's unit. relayout() asks the window manager
            // to measure again with the new content.
            relayout()
            view.invalidate()
        }
    }

    /** The row list for the current state; rebuilt when the selection or the style changes. */
    private fun refreshRows() {
        val view = canvas ?: return
        applyAppearance()
        val rows = buildRows()
        if (rows != view.rows) view.rows = rows
        applySelection(view)
    }

    /**
     * Points the canvas at the current selection.
     *
     * With nothing selected the only row is the "No metrics selected" placeholder, which is useless
     * unless it can be tapped: the window becomes touchable and the pill opens the settings that let
     * the user pick metrics again. With any selection the readout goes back to letting taps through
     * to the game, which is why the flags are recomputed here and not only at window creation.
     */
    private fun applySelection(view: OverlayCanvasView) {
        val enabled = enabledMetrics
        val empty = enabled.isEmpty()
        if (view.enabledMetrics == enabled && view.isClickable == empty) return
        view.enabledMetrics = enabled
        view.isClickable = empty
        view.setOnClickListener(
            if (empty) View.OnClickListener { openOverlaySettings() } else null
        )
        val params = overlayParams ?: return
        val flags = flagsFor(moveMode = isMoveMode, touchable = empty)
        if (params.flags == flags) return
        val updated = WindowManager.LayoutParams().apply {
            copyFrom(params)
            this.flags = flags
            alpha = alphaFor(flags)
        }
        // A rejected layout update leaves the mode as it was; the next rebuild retries and the rows
        // themselves already reflect the selection.
        if (runCatching { checkNotNull(windowManager).updateViewLayout(view, updated) }.isSuccess) {
            overlayParams = updated
        }
    }

    private fun openOverlaySettings() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_OVERLAY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
    }

    /**
     * Resolves the selected metrics into rows for the current state.
     *
     * The metrics come from the engine's latest state, so a rebuild triggered by a style change shows
     * the same numbers rather than a block of "reading…" waiting for the next poll. The selection is
     * applied inside [OverlayRows.build]: a metric with no reading still yields a row carrying its
     * reason, so "deselected" cannot be filtered out afterwards by looking at the row contents.
     */
    private fun buildRows(): List<OverlayRow> {
        val state = metricsEngine.state.value
        val collecting = { have: Long, need: Long ->
            getString(R.string.overlay_row_collecting_count, have, need)
        }
        return OverlayRows.build(
            style = appearance.style,
            metrics = OverlayMetric.entries.sortedBy { it.ordinal },
            state = state,
            appearance = appearance,
            label = { getString(it.labelRes) },
            reason = { getString(it.labelRes) },
            noRowsLabel = getString(R.string.overlay_row_none),
            noTailLabel = getString(R.string.core_read_no_histogram),
            collectingPattern = collecting,
            enabled = enabledMetrics
        )
    }

    /** Keeps the history buffers at the configured duration; called only when the appearance changes. */
    private fun trimHistories() {
        val cap = appearance.graphSeconds.coerceIn(
            OverlayAppearance.MIN_GRAPH_SECONDS,
            OverlayAppearance.MAX_GRAPH_SECONDS
        )
        while (fpsHistory.size > cap) fpsHistory.removeFirst()
        while (frameTimeHistory.size > cap) frameTimeHistory.removeFirst()
    }

    /**
     * Feeds the window from the engine's state.
     *
     * The drawing rate follows the telemetry rate (about once a second for the frame rows), and the
     * graph series are appended here rather than sampled separately: no extra provider, no second
     * polling loop, and a hidden overlay simply has no view to invalidate.
     */
    private fun startUpdating() {
        serviceScope.launch {
            // StateFlow already conflates equal emissions; rows and graph series are additionally
            // diffed below so unchanged display output never triggers a layout pass.
            metricsEngine.state.collect { state ->
                val view = canvas ?: return@collect
                pushHistory(state)
                val rows = buildRows()
                if (rows != view.rows) view.rows = rows
                val fps = fpsHistory.toFloatArray()
                if (!fps.contentEquals(view.fpsSeries)) view.fpsSeries = fps
                val frameTimes = frameTimeHistory.toFloatArray()
                if (!frameTimes.contentEquals(view.frameTimeSeries)) view.frameTimeSeries = frameTimes
                applySelection(view)
                // No unconditional relayout here: OverlayCanvasView invokes onLayoutInvalidated only
                // when its measured content size actually changes, so ticking values no longer spam
                // WindowManager.updateViewLayout every second.
            }
        }
    }

    /**
     * The window's full width.
     *
     * Taken from the service's own resources rather than [DisplayMetricsProvider]: the readout has to
     * be clamped on the very first layout, and the provider's snapshot can legitimately be
     * unavailable at that instant — which left the window unbounded and the right-hand units drawn
     * off the edge of the screen. The provider stays the authority for *reported* display facts.
     */
    private fun displayWidthPx(): Int = resources.displayMetrics.widthPixels

    private fun overlayMarginPx(): Int = (resources.displayMetrics.density * 8f).toInt()

    /**
     * Re-measures the window after its content, its appearance or its position changed.
     *
     * The width ceiling is recomputed here rather than once at start: the window's usable width
     * depends on where it sits, and an overlay dragged halfway across the screen has only half a
     * screen to draw in. Without this the right-hand columns ran off the edge on the *position* the
     * user chose, which looks like a rendering fault rather than a limit.
     */
    private fun relayout() {
        val view = overlayView ?: return
        val params = overlayParams ?: return
        (view as? OverlayCanvasView)?.maxWidthPx = usableWidthPx(params.x)
        runCatching { windowManager?.updateViewLayout(view, params) }
            .onFailure { stopSelf() }
    }

    /** How much screen is left to the right of [x], less a margin. */
    private fun usableWidthPx(x: Int): Int {
        val total = displayWidthPx()
        if (total == Int.MAX_VALUE) return Int.MAX_VALUE
        return (total - x - overlayMarginPx()).coerceAtLeast(MIN_WINDOW_WIDTH_PX)
    }

    /** Appends one sample per state emission, bounded by the configured graph duration. */
    private fun pushHistory(state: MetricsState) {
        state.fps?.let { fps ->
            fpsHistory.addLast(fps.toFloat())
            while (fpsHistory.size > appearance.graphSeconds) fpsHistory.removeFirst()
        }
        // The average of the interval: a histogram mean is the only frame-time figure every provider
        // can produce, and a graph drawn from it cannot invent spikes that were not measured.
        state.frameTimeAvgMs?.let { ms ->
            frameTimeHistory.addLast(ms.toFloat())
            while (frameTimeHistory.size > appearance.graphSeconds) frameTimeHistory.removeFirst()
        }
    }

    /**
     * Window flags for a mode.
     *
     * `NOT_FOCUSABLE` is kept in both: the readout must never take the IME or the back key from the
     * game. Only touchability changes — which is the whole of the difference between the two modes.
     */
    private fun flagsFor(moveMode: Boolean, touchable: Boolean = false): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        // Touchability has three reasons: dragging, and the placeholder pill that opens the settings
        // which fix an empty selection. Everything else must let taps through to the game.
        return base or if (moveMode || touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    }

    /**
     * Window alpha paired with [flagsFor].
     *
     * A `FLAG_NOT_TOUCHABLE` window left at the default alpha of 1.0 is clamped to 0.80 by
     * WindowManager, which logs a warning on every layout pass. Declaring the same 0.80 keeps the
     * readout's appearance explicit and the log quiet; a touchable window (move mode, or the
     * placeholder pill) stays fully opaque.
     */
    private fun alphaFor(flags: Int): Float =
        if (flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0) NOT_TOUCHABLE_ALPHA else 1f

    private fun setMoveMode(enabled: Boolean): Boolean {
        if (isMoveMode == enabled) return true
        val view = overlayView ?: return false
        val params = overlayParams ?: return false
        val updatedFlags = flagsFor(moveMode = enabled, touchable = enabledMetrics.isEmpty())
        val updated = WindowManager.LayoutParams().apply {
            copyFrom(params)
            flags = updatedFlags
            alpha = alphaFor(updatedFlags)
        }
        if (runCatching { checkNotNull(windowManager).updateViewLayout(view, updated) }.isFailure) {
            stopSelf()
            return false
        }
        overlayParams = updated
        isMoveMode = enabled
        view.foreground = if (enabled) ContextCompat.getDrawable(this, R.drawable.bg_perf_move_halo) else null

        // The notification's action is the backstop exit from move mode, so it has to track the mode.
        ignoreFailure {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildNotification())
        }

        isInMoveMode = enabled
        sendBroadcast(
            Intent(ACTION_MOVE_MODE_CHANGED)
                .setPackage(packageName)
                .putExtra(EXTRA_MOVE_MODE, enabled)
        )
        return true
    }

    private fun attachDragHandler(view: View) {
        // Params are absolute from the top-left corner, so the drag tracks them directly.
        var startRawX = 0f
        var startRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        view.setOnTouchListener { _, event ->
            val params = overlayParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Bounds are resolved per drag, not per move event, and a rotation or a
                    // resolution change between drags can only be observed here: this runs on the
                    // main thread for every ACTION_MOVE, and re-reading WindowManager a hundred
                    // times a second inside an overlay whose entire purpose is not to cost the
                    // game frames would be self-defeating.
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
                        // A touch that never passed the slop is a tap, not a drag. Nothing is bound
                        // to it, but it is still dispatched so the view reports the click to
                        // accessibility services rather than swallowing it.
                        view.performClick()
                    }
                    true
                }

                else -> false
            }
        }
    }

    /**
     * Holds a position inside the display, keeping the whole panel on-screen.
     *
     * A null [dragBounds] means the display or the view could not be read, and the position is
     * returned untouched: [DisplayMetricsProvider] reports that honestly instead of inventing a
     * size, and clamping against a made-up number would move the readout somewhere the user did
     * not put it.
     */
    private fun clampToDisplay(x: Int, y: Int): Pair<Int, Int> =
        dragBounds?.clamp(x, y) ?: (x to y)

    /**
     * Re-reads the display and caches the legal travel range.
     *
     * Called when a drag starts, when a stored position is applied, and on a configuration change —
     * the only moments the answer can differ, including a `wm size` change made by this app's own
     * Resolution Changer. The view's own size is part of the range, so an unmeasured view leaves
     * the bounds null rather than clamping against a guess.
     */
    private fun refreshDragBounds() {
        val snapshot = displayMetricsProvider.current()
        val view = overlayView
        dragBounds = if (!snapshot.isValid || view == null || view.width == 0 || view.height == 0) {
            null
        } else {
            val margin = (MOVE_EDGE_MARGIN_DP * resources.displayMetrics.density).roundToInt()
            OverlayPosition.bounds(
                displayWidth = snapshot.widthPixels,
                displayHeight = snapshot.heightPixels,
                viewWidth = view.width,
                viewHeight = view.height,
                marginPx = margin
            )
        }
    }

    /**
     * Re-clamps the readout after a rotation or resolution change.
     *
     * A position saved in portrait can sit outside a landscape screen's shorter axis, which would
     * leave the panel off the display — and in move mode, un-grabbable. Only the live window moves:
     * the stored value is deliberately left alone, so a later show puts the readout back where the
     * user left it instead of at a position flattened to the old screen's edge.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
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
    }

    /**
     * Moves the window to the stored position.
     *
     * Clamped on read as well as on drag: the stored value may have been saved at a resolution the
     * app's own Resolution Changer has since replaced, so a position that was on-screen when
     * written can be off it now.
     */
    private fun applyStoredPosition() {
        val view = overlayView ?: return
        val params = overlayParams ?: return
        // Bounds are re-read here because this path is reached from a reset or a fresh show, with
        // no preceding drag to have refreshed them.
        refreshDragBounds()
        val (x, y) = clampToDisplay(positionStore.x, positionStore.y)
        params.x = x
        params.y = y
        ignoreFailure { windowManager?.updateViewLayout(view, params) }
    }

    /**
     * The ongoing notification, with a quick-toggle and a Stop action so the overlay can be
     * driven entirely from the shade.
     *
     * The toggle's label follows the window's state, so the notification is re-posted by the
     * toggle branch of onStartCommand — a stale "Hide" on a hidden overlay would make the
     * button look broken. While move mode is on the notification carries a "Done moving" action as
     * the backstop exit — reachable even if the in-app button is behind the game. onDestroy removes
     * the window, stops the metrics engine, and clears [isRunning] — the same teardown the in-app
     * switch's stopService gets.
     * getForegroundService rather than getService, because from API 26 a service started from a
     * notification action must call startForeground, which onStartCommand does on entry.
     */
    private fun buildNotification(): android.app.Notification {
        val toggle = android.app.PendingIntent.getForegroundService(
            this,
            REQUEST_TOGGLE,
            Intent(this, PerformanceOverlayService::class.java).setAction(ACTION_TOGGLE),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val stop = android.app.PendingIntent.getForegroundService(
            this,
            REQUEST_STOP,
            Intent(this, PerformanceOverlayService::class.java).setAction(ACTION_STOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(
                if (isMoveMode) {
                    getString(R.string.gt_svc_perf_moving)
                } else {
                    getString(R.string.gt_svc_perf_title)
                }
            )
            .setSmallIcon(R.drawable.ic_stat_name)
            .setOngoing(true)
            .setGroup(CatsmokerNotifications.GROUP_KEY)
            .addAction(R.drawable.ic_action_name, if (overlayView != null) getString(R.string.gt_svc_perf_hide) else getString(R.string.gt_svc_perf_show), toggle)
            .addAction(R.drawable.ic_action_name, getString(R.string.notification_stop), stop)

        if (isMoveMode) {
            builder.setContentText(getString(R.string.gt_svc_perf_taking))
            val done = android.app.PendingIntent.getService(
                this,
                REQUEST_EXIT_MOVE_MODE,
                Intent(this, PerformanceOverlayService::class.java).setAction(ACTION_EXIT_MOVE_MODE),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(R.drawable.ic_action_name, getString(R.string.gt_svc_perf_done), done)
        }
        return builder.build()
    }

    override fun onDestroy() {
        CatsmokerNotifications.detachOwner(this, "PerfOverlay")
        hideOverlay()
        isMoveMode = false
        isInMoveMode = false
        if (isRunning) metricsEngine.release(this)
        serviceScope.cancel()
        isRunning = false
        // The overlay is gone by every path that ends here, so the boot receiver must not
        // resurrect it. A hard process kill skips this — the flag then stays true and the
        // overlay comes back on the next boot, which is the same tradeoff the reference makes:
        // erring towards restoring what the user last had on.
        prefs.edit { putBoolean(KEY_WAS_RUNNING, false) }
        sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        CatsmokerNotifications.ensureGroup(nm)
        nm.createNotificationChannel(
            CatsmokerNotifications.channel(CHANNEL_ID, getString(R.string.gt_svc_perf_channel), NotificationManager.IMPORTANCE_LOW)
        )
    }

    companion object {
        /** Alpha for a window that passes touches through; matches the cap WindowManager applies. */
        private const val NOT_TOUCHABLE_ALPHA = 0.8f

        var isRunning = false

        /** Whether the readout is currently taking touches. Mirrored to the UI so the card can say so. */
        var isInMoveMode = false

        /** Ends the service from the notification's Stop action; onDestroy does the real teardown. */
        const val ACTION_STOP = "com.catsmoker.app.STOP_PERFORMANCE_OVERLAY"
        /** The notification's quick-toggle: hide or re-show the window without stopping. */
        const val ACTION_TOGGLE = "com.catsmoker.app.TOGGLE_PERFORMANCE_OVERLAY"

        /** Enters, exits, or undoes move mode; each is delivered to the running service. */
        const val ACTION_ENTER_MOVE_MODE = "com.catsmoker.app.PERF_OVERLAY_ENTER_MOVE_MODE"
        const val ACTION_EXIT_MOVE_MODE = "com.catsmoker.app.PERF_OVERLAY_EXIT_MOVE_MODE"
        const val ACTION_RESET_POSITION = "com.catsmoker.app.PERF_OVERLAY_RESET_POSITION"

        /** Re-reads the enabled metric set after the user changes it in the app. */
        const val ACTION_REFRESH_METRICS = "com.catsmoker.app.PERF_OVERLAY_REFRESH_METRICS"

        /** The service's own reports, so the UI follows what it did rather than what was asked. */
        const val ACTION_SERVICE_STARTED = "com.catsmoker.app.PERF_OVERLAY_STARTED"
        const val ACTION_SERVICE_STOPPED = "com.catsmoker.app.PERF_OVERLAY_STOPPED"
        const val ACTION_MOVE_MODE_CHANGED = "com.catsmoker.app.PERF_OVERLAY_MOVE_MODE_CHANGED"
        const val EXTRA_MOVE_MODE = "move_mode"

        const val PREFS_NAME = "overlay_prefs"
        const val KEY_WAS_RUNNING = "perf_overlay_was_running"

        /** Keeps a dragged readout off the physical edges, where a cutout or rounded corner could clip it. */
        private const val MOVE_EDGE_MARGIN_DP = 16f

        /** Even an overlay dragged to the right edge keeps enough width for one short row. */
        private const val MIN_WINDOW_WIDTH_PX = 220

        private const val CHANNEL_ID = "perf_overlay_channel"
        private const val NOTIFICATION_ID = 104
        private const val REQUEST_STOP = 0
        private const val REQUEST_TOGGLE = 1
        private const val REQUEST_EXIT_MOVE_MODE = 2
    }
}
