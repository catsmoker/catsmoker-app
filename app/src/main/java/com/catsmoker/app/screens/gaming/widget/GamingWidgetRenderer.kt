package com.catsmoker.app.screens.gaming.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.catsmoker.app.R
import com.catsmoker.app.format.ignoreFailure
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.screens.gaming.GameSettingsStore
import com.catsmoker.app.screens.gaming.automation.GameAutomation
import com.catsmoker.app.screens.gaming.mode.GamingEngine
import com.catsmoker.app.screens.gaming.mode.GamingModeService
import com.catsmoker.app.system.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Draws the one-button Boost widget and performs its single action.
 *
 * Everything here reuses the app's existing paths rather than inventing widget-specific ones, and
 * the action is the *same* one the card's power button takes: [GamingModeService] with
 * `ACTION_PREPARE` — carrying the same `EXTRA_GAME` the card sends, read back from
 * [GameSettingsStore.selection] so the widget activates the game the user last picked (or the
 * defaults when none is selected) — which runs the activation inside the app's own foreground
 * holder.
 *
 * ## Why the tap used to leave the widget unchanged
 *
 * It was not the redraw. A tap in a cold process did reach the receiver, did start the sweep, and
 * did redraw — `Idle` → `Enabling` → `Active` — and then the whole session was torn down again
 * about ten seconds later, so the widget fell back to `BOOST` and looked like a button that had
 * never done anything.
 *
 * The cause was the foreground service. The tap used to call
 * [GameAutomation.prepareFromUi] straight from the receiver, and the holder was only started once the
 * sweep had finished — twenty-odd seconds after the tap. By then the launcher's short
 * foreground-start allowance, granted when the user touched the widget, had expired, so
 * `startForegroundService` threw `ForegroundServiceStartNotAllowedException`, and the catch that
 * keeps a half-written session from being left behind reverted everything.
 *
 * So the holder is started **first**, inside the allowance, and the sweep runs inside it — exactly
 * what the in-app power button does.
 *
 * ## Why the widget also paints before it knows
 *
 * The sweep is slow (it suspends a hundred packages). Waiting for the engine to publish `Enabling`
 * left the button looking dead for a second or more after each tap, so a tap now paints the
 * working face immediately and lets the engine's own state take over as soon as it has something
 * to say.
 */
@Singleton
class GamingWidgetRenderer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gamingEngine: GamingEngine,
    private val gameAutomation: GameAutomation,
    private val shellRunner: ShellRunner,
    private val gameSettingsStore: GameSettingsStore,
    private val canvas: GamingWidgetCanvas
) {

    /** Owned by this singleton: a toggle has to outlive the broadcast that asked for it. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val verifying = AtomicBoolean(false)

    /** The running arc's animation, one at a time; null when nothing is sweeping. */
    private val spin = AtomicReference<Job?>(null)

    /**
     * Until when the tap owns the working face, in `elapsedRealtime()` milliseconds. Zero means
     * "the engine is the only truth".
     *
     * A start gets a long window because the engine takes a second or more to publish its first
     * transition; a stop only needs a short floor, because its sweep can finish in a few
     * milliseconds — faster than one frame of the arc that is supposed to animate it.
     */
    @Volatile private var optimisticUntil = 0L

    /** The redraw owed to the user when the optimistic window above runs out. */
    private val scheduled = AtomicReference<Job?>(null)

    /** Where the working arc currently points, in degrees. */
    @Volatile private var spinDegrees = 0f

    /**
     * Which way the tap that opened the optimistic window was going: true when it starts a
     * session, false when it reverts one. Read by [modelFor] to decide what the engine reaching
     * the tap's goal looks like, so the paint can never outlive the answer it was waiting for.
     */
    @Volatile private var optimisticStarts = true

    /**
     * The engine's own answer, with the tap's optimism left out of it.
     *
     * Split out of [currentModel] so a caller that already has the engine's verdict ([refreshAll])
     * does not have to ask for it twice.
     */
    private fun engineModel(): GamingWidgetModel = GamingWidgetRender.resolve(
        state = gamingEngine.state.value,
        hasPrivilege = shellRunner.hasPrivilege(),
        // The authoritative gate: the same predicate GameAutomation refuses on, never a second
        // copy of the preference key that could drift out of step with it.
        termsAccepted = gameAutomation.prepareUnavailableReason(null, requireInventoryConsent = false) == null
    )

    /**
     * The state the button would draw right now, from the same facts the card shows, plus the one
     * piece of UI-only state a tap owns: the working face painted ahead of the engine.
     *
     * A pure read: the window is set by [holdWorkingFace] and cleared by [stopAnimation], never
     * here — so two callers reading it can never disagree about whose turn it is to clear it.
     */
    fun currentModel(): GamingWidgetModel = modelFor(engineModel())

    /**
     * Layers the tap's optimistic window over an already-resolved engine verdict.
     *
     * The window paints WORKING over the engine, with one exception: the state the tap was aiming
     * for. A restore that finishes in ten milliseconds, or a sweep the engine gives up on, lands on
     * its goal long before the floor expires, and the goal is the answer the user is waiting for — so
     * the engine wins there and the card settles immediately instead of holding a spinner over it.
     */
    private fun modelFor(resolved: GamingWidgetModel): GamingWidgetModel {
        if (!optimisticActive()) return resolved
        val reachedGoal = if (optimisticStarts) {
            // Starting: anything the engine reports that is no longer the idle card is progress or
            // the finished session — both are better answers than a spinner.
            resolved.status != GamingWidgetStatus.IDLE
        } else {
            // Stopping: only Idle means the revert actually landed.
            resolved.status == GamingWidgetStatus.IDLE
        }
        if (reachedGoal) return resolved
        return resolved.copy(
            status = GamingWidgetStatus.WORKING,
            statusLabel = R.string.widget_gaming_status_working,
            showEmblem = false,
            showSpinner = true,
            powerEnabled = false,
            powerStarts = false
        )
    }

    private fun optimisticActive(): Boolean =
        optimisticUntil != 0L && SystemClock.elapsedRealtime() < optimisticUntil

    /**
     * Shows the working face for at least [windowMs] and books the redraw that ends it.
     *
     * The booking is the half that makes the floor real: the engine's last word may already have
     * arrived (a restore that finished in ten milliseconds), and a `StateFlow` that has stopped
     * changing never emits again — without a redraw on a timer the arc would stay up until the
     * spin backstop gave out, instead of settling to the resting face when the floor expired.
     */
    private fun holdWorkingFace(windowMs: Long, starts: Boolean) {
        // Assigned, not `maxOf`: the window belongs to the tap that just happened. A restore
        // tapped inside a start's 25 s window has to shorten it, or the spinner would outlive the
        // session it was drawn for.
        val until = SystemClock.elapsedRealtime() + windowMs
        optimisticStarts = starts
        optimisticUntil = until
        refreshAll()
        // Scheduled from the deadline itself, never from `windowMs`: the two differ as soon as a
        // second tap moved the deadline, and a redraw that lands before it redraws WORKING and
        // leaves nothing to settle the card when the window actually ends.
        scheduled.getAndSet(
            scope.launch {
                delay((until - SystemClock.elapsedRealtime()).coerceAtLeast(0L) + REDRAW_SLACK_MS)
                refreshAll()
            }
        )?.cancel()
    }

    /**
     * One RemoteViews build for one placed widget.
     *
     * The canvas is painted at *this* widget's bounds, so a 1x1 cell and a 4x4 block get art drawn
     * for their own proportions — the same widget on the same home screen at two sizes.
     */
    fun buildViews(options: Bundle?, model: GamingWidgetModel = currentModel()): RemoteViews {
        val (widthDp, heightDp) = boundsOf(options)
        return viewsFor(model, renderBitmap(model, widthDp, heightDp))
    }

    /**
     * The RemoteViews for one placement over an already-painted face.
     *
     * Split from [buildViews] so [refreshAll] can paint each distinct size once and hand the same
     * bitmap to every widget that sits at it, instead of painting one per placement.
     */
    private fun viewsFor(model: GamingWidgetModel, bitmap: Bitmap): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_gaming_mode)
        views.setImageViewBitmap(R.id.widget_boost_canvas, bitmap)
        views.setContentDescription(R.id.widget_boost_root, context.getString(model.statusLabel))
        // The arc that spins while a sweep runs. Only that state reveals it, and the canvas draws
        // no emblem and no word for it, so nothing can overlap it.
        views.setViewVisibility(
            R.id.widget_boost_spinner,
            if (model.showSpinner) View.VISIBLE else View.GONE
        )
        views.setFloat(R.id.widget_boost_spinner, "setRotation", spinDegrees)
        // A dimmed face while a toggle runs: the tap is refused by the engine anyway, and the
        // widget has no other way to say "not now". (`setViewEnabled` does not exist on
        // RemoteViews, and `View.setAlpha` takes a float — an int here throws ActionException in
        // the host and the launcher shows "Can't load widget" instead of the card.)
        views.setFloat(R.id.widget_boost_root, "setAlpha", if (model.powerEnabled) 1f else 0.92f)
        // The click goes to the non-exported action receiver, not to the (necessarily exported)
        // widget provider: a PendingIntent broadcast is delivered under this app's own identity,
        // so nobody else can reach it.
        //
        // A tap that can only lead into the app is the exception: it has to be an *activity*
        // PendingIntent, because an activity started from a background receiver is refused by the
        // platform's background-activity-launch rules, while a widget's own PendingIntent is
        // allowed. That is the whole difference between "the button does nothing" and "the button
        // opens the screen where the missing permission is granted".
        views.setOnClickPendingIntent(
            R.id.widget_boost_root,
            if (model.openAppOnTap) openAppIntent()
            else actionIntent(GamingWidgetActionReceiver.ACTION_TOGGLE_GAMING, REQUEST_GAMING)
        )
        return views
    }

    /** Paints the widget face at the pixel size its cell can safely carry. */
    fun renderBitmap(model: GamingWidgetModel, widthDp: Int, heightDp: Int): Bitmap {
        val (boundedWidth, boundedHeight) = GamingWidgetCanvasSpec.boundsDp(widthDp, heightDp)
        val density = context.resources.displayMetrics.density
        val size = GamingWidgetCanvasSpec.pixelSize(boundedWidth, boundedHeight, density)
        return canvas.render(
            model = model,
            size = size,
            roomy = GamingWidgetCanvasSpec.hasRoomForLabel(boundedWidth, boundedHeight),
            density = density
        )
    }

    /**
     * The widget's real size in dp, from the launcher's options.
     *
     * The host's `OPTION_APPWIDGET_MIN_*` pair is not trusted on its own: some launchers report the
     * portrait width next to the landscape height, which drew art for an aspect the widget does not
     * have (and the host then stretched it). The `OPTION_APPWIDGET_SIZES` list that arrived with
     * API 31 carries the honest pairs, and [GamingWidgetCanvasSpec.currentBounds] picks the one for
     * the orientation the phone is in.
     */
    private fun boundsOf(options: Bundle?): Pair<Int, Int> {
        val minWidth = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0
        val minHeight = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) ?: 0
        val portrait = context.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        return GamingWidgetCanvasSpec.currentBounds(minWidth, minHeight, widgetSizes(options), portrait)
    }

    /** The host's list of valid (width, height) pairs in dp, empty on anything older than API 31. */
    private fun widgetSizes(options: Bundle?): List<Pair<Int, Int>> {
        if (options == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyList()
        val sizes: List<SizeF>? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
            } else {
                @Suppress("DEPRECATION")
                options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            }
        }.getOrNull()
        return sizes?.map { it.width.roundToInt() to it.height.roundToInt() } ?: emptyList()
    }

    /** Re-draws every instance currently on a home screen; a no-op when none is placed. */
    fun refreshAll() {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, GamingModeWidgetProvider::class.java))
        if (ids.isEmpty()) {
            // Nothing left to turn: drop the arc before it ticks for a widget that is gone.
            stopSpin()
            return
        }
        val model = modelFor(engineModel())
        // One face per distinct cell size: two widgets dragged to the same bounds are the same
        // picture, and painting it twice is a second full-canvas render plus a second bitmap.
        val faces = HashMap<Pair<Int, Int>, Bitmap>()
        ids.forEach { id ->
            val options = runCatching { manager.getAppWidgetOptions(id) }.getOrNull()
            val bounds = boundsOf(options)
            val bitmap = faces.getOrPut(bounds) { renderBitmap(model, bounds.first, bounds.second) }
            // A host that has gone away between the lookup and the write throws from the binder
            // call; one placement failing must not stop the other placements from being drawn.
            ignoreFailure { manager.updateAppWidget(id, viewsFor(model, bitmap)) }
        }
        // The arc only turns while a sweep is running, and that is the only time this singleton
        // spends anything on animation: a placement with no sweep costs nothing at all.
        when {
            model.showSpinner -> startSpin()
            else -> stopSpin()
        }
    }

    /**
     * Turns the arc while a sweep runs.
     *
     * A widget cannot run its own animation, and the two drawable-level animations are not painted
     * by the widget host at all, so the motion is a rotation this process pushes: one float per
     * frame, on one small view, for the twenty-odd seconds a sweep lasts. The face itself is not
     * resent per frame, which is what keeps a spinning arc from costing a bitmap per tick.
     */
    @Synchronized
    private fun startSpin() {
        if (spin.get()?.isActive == true) return
        // Launched and published under the same lock: two redraws arriving together can no longer
        // both read "nothing running" and leave two loops pushing a rotation every 80 ms.
        spin.set(scope.launch {
            val manager = AppWidgetManager.getInstance(context)
            // A backstop, not a frame limit: the arc normally stops when the engine leaves the
            // working state. If a sweep ever failed to publish that transition, the loop still
            // ends instead of painting for the life of the process.
            val deadline = SystemClock.elapsedRealtime() + SPIN_MAX_MS
            while (isActive && SystemClock.elapsedRealtime() < deadline) {
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, GamingModeWidgetProvider::class.java)
                )
                if (ids.isEmpty()) break
                spinDegrees = (spinDegrees + SPIN_STEP_DEGREES) % 360f
                val turned = RemoteViews(context.packageName, R.layout.widget_gaming_mode).apply {
                    setFloat(R.id.widget_boost_spinner, "setRotation", spinDegrees)
                }
                ids.forEach { id ->
                    ignoreFailure { manager.updateAppWidget(id, turned) }
                }
                delay(SPIN_FRAME_MS)
            }
        })
    }

    @Synchronized
    private fun stopSpin() {
        spin.getAndSet(null)?.cancel()
        spinDegrees = 0f
    }

    /**
     * Stops the arc when the last widget is removed.
     *
     * [refreshAll] already stops it on the next redraw, but a removed widget gets no redraw: the
     * provider hears about it through [GamingModeWidgetProvider.onDisabled], which fires when the
     * last placement goes, so the stop is asked for here rather than left to whatever the engine
     * does next.
     */
    fun stopAnimation() {
        scheduled.getAndSet(null)?.cancel()
        optimisticUntil = 0L
        stopSpin()
    }

    /** Re-draws one widget after the launcher reports that its cell bounds changed. */
    fun refreshAfterResize(id: Int, options: Bundle?) {
        val manager = AppWidgetManager.getInstance(context)
        ignoreFailure { manager.updateAppWidget(id, buildViews(options)) }
    }

    /**
     * Re-verifies root/Shizuku and then redraws, so the placed widget tells the truth after a
     * process start instead of showing the cached "no privilege" of a cold process.
     *
     * Idempotent and cheap: a warm process answers from the live shell, and a redraw with nothing
     * on the home screen costs one lookup.
     */
    fun verifyAndRefresh() {
        if (!verifying.compareAndSet(false, true)) return
        scope.launch {
            try {
                ensurePrivilegeFresh()
                refreshAll()
            } finally {
                verifying.set(false)
            }
        }
    }

    /**
     * The button: starts a session when the engine is idle, reverts the one on record when it is
     * active or interrupted, and opens the app when the tap cannot be honoured.
     *
     * Runs on this singleton's scope rather than on the broadcast's thread: the re-verify below is
     * a binder call and a bounded `su` probe, neither of which belongs on the main thread.
     */
    fun onGamingTap() {
        scope.launch {
            ensurePrivilegeFresh()
            val model = currentModel()
            if (model.openAppOnTap) {
                // Redraw first: the re-verify may have just found the privilege that was missing
                // when the widget was drawn, and the tap must not leave the old `Grant` behind.
                refreshAll()
                openApp()
                return@launch
            }
            if (!model.powerEnabled) return@launch
            if (model.powerStarts) {
                startSession()
            } else {
                stopSession()
            }
            refreshAll()
        }
    }

    /**
     * Starts Gaming Mode from a home screen tap.
     *
     * Two steps, in this order and for this reason: paint the working face (so the button answers
     * the tap in the same frame), then hand the work to [GamingModeService], whose `.onCreate`
     * takes the foreground before the sweep begins. The service has to be started *now* — the
     * launcher's foreground-start allowance for this interaction is seconds long, and the sweep is
     * not.
     */
    private fun startSession() {
        holdWorkingFace(OPTIMISTIC_WINDOW_MS, starts = true)
        // The game the user last picked in the app, exactly as the card's own power button sends
        // it: `null` is the defaults session, which is what the card starts with nothing selected.
        val started = runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, GamingModeService::class.java)
                    .setAction(GamingModeService.ACTION_PREPARE)
                    .putExtra(GamingModeService.EXTRA_GAME, gameSettingsStore.selection.value.packageName)
            )
        }.isSuccess
        if (!started) {
            // The platform refused the holder (battery restriction, no notification permission).
            // Never leave a working face over a tap that will not happen: drop the optimism and
            // open the app, where the same refusal is named on the card.
            optimisticUntil = 0L
            scheduled.getAndSet(null)?.cancel()
            refreshAll()
            openApp()
        }
    }

    /**
     * Turns Gaming Mode off from a home screen tap.
     *
     * The restore is the mirror image of the start and the one place it is not symmetric: it can
     * finish before the widget has painted the working face at all. The sweep takes twenty-odd
     * seconds to suspend a hundred packages, but lifting the suspension is one command — so the
     * engine went `Active` -> `Disabling` -> `Idle` inside a single frame, and the arc that was
     * meant to say "working" was visible for about a millisecond before the card settled back to
     * `BOOST`. That is a flicker, not feedback.
     *
     * So the working face is held by the widget itself for [TURN_OFF_FLOOR_MS], regardless of how
     * quickly the engine answers: the floor is set before the restore starts, so the arc is up from
     * the first frame of the tap and stays up long enough to be seen to turn, then the scheduled
     * redraw settles the card onto whatever the engine actually says.
     */
    private suspend fun stopSession() {
        holdWorkingFace(TURN_OFF_FLOOR_MS, starts = false)
        gameAutomation.restoreFromUi()
        refreshAll()
    }

    /**
     * Re-verifies the privileged channels when the cached answer says "no privilege".
     *
     * Both halves of [ShellRunner.hasPrivilege] are cached verdicts, so a cold process answers
     * false even on a rooted phone — that is what sent every widget tap into the app. A warm
     * process returns immediately; a cold one waits for the bounded probe instead of deciding on
     * an answer that has not been asked for yet.
     */
    private suspend fun ensurePrivilegeFresh() {
        if (shellRunner.hasPrivilege()) return
        withTimeoutOrNull(PRIVILEGE_VERIFY_BOUND_MS) {
            ignoreFailure { shellRunner.refreshPrivilegedChannels() }
        }
    }

    private fun openApp() {
        ignoreFailure { context.startActivity(appIntent()) }
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_OPEN,
        appIntent(),
        PENDING_FLAGS
    )

    private fun appIntent(): Intent = Intent(context, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, GamingWidgetActionReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(context, requestCode, intent, PENDING_FLAGS)
    }

    private companion object {
        const val REQUEST_OPEN = 1301
        const val REQUEST_GAMING = 1302

        /**
         * How long the working face is allowed to stand in for the engine before the widget admits
         * it does not know. Long enough to cover the sweep starting, short enough that a tap that
         * died leaves a button, not a spinner.
         */
        const val OPTIMISTIC_WINDOW_MS = 25_000L

        /**
         * How long a turn-off keeps the working face up when the engine finishes faster than the
         * eye can see. Long enough for the arc to turn a full revolution and a half at
         * [SPIN_STEP_DEGREES] per [SPIN_FRAME_MS], short enough that turning the widget off never
         * feels slow.
         */
        const val TURN_OFF_FLOOR_MS = 450L

        /** A frame of slack: the redraw must land after the window it is scheduled for, never in it. */
        const val REDRAW_SLACK_MS = 32L

        /**
         * How long a widget tap waits for the privilege re-verify before it gives up and opens the
         * app. Long enough for a real Shizuku binder check or a granted `su` to answer, short
         * enough that a background broadcast is never held behind an unanswered prompt.
         */
        const val PRIVILEGE_VERIFY_BOUND_MS = 5_000L

        /**
         * The arc's frame rate. Slower than the display's, because every frame is a binder call and
         * an arc this thin reads as smooth at twelve steps a second.
         */
        const val SPIN_FRAME_MS = 80L
        const val SPIN_STEP_DEGREES = 24f

        /**
         * The longest the arc may turn on one sweep. A real sweep takes about twenty seconds;
         * this is generous enough to outlast one and short enough that a stuck state cannot leave
         * a coroutine and a binder call every 80 ms behind.
         */
        const val SPIN_MAX_MS = 45_000L
        const val PENDING_FLAGS =
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }
}
