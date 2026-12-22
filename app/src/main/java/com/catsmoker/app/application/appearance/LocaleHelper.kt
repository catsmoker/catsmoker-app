package com.catsmoker.app.application.appearance

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.core.app.LocaleManagerCompat
import java.util.Locale
import com.catsmoker.app.format.ignoreFailure

/**
 * Manual per-app locale wrapping (no appcompat dependency in this app, so
 * `AppCompatDelegate.setApplicationLocales` is unavailable).
 *
 * Both the [android.app.Application] and the activity route `attachBaseContext` through
 * [wrap], so Compose resources, ViewModel `getString` calls, services and notifications
 * all resolve the saved language. Changing the language restarts the process (the
 * Settings/onboarding screens emit that): a bare activity `recreate()` leaves the
 * application context — and every cached `getString` in the surviving ViewModels,
 * engine state and running services — on the previous language, which is how
 * English-selected UI kept showing Arabic until the process died.
 */
object LocaleHelper {

    /**
     * Normalizes a stored tag to the standard form this build ships (`ar`, `en`, `es`, `pt`,
     * `zh`, `pa`, `ckb`, …) or `""` (system).
     *
     * Every legacy region tag folds onto its consolidated standard (`ar-EG` → `ar`,
     * `pt-BR` → `pt`, `zh-TW` → `zh`, `en-GB` → `en`); a bare language subtag of a language
     * shipped in two standards lands on its primary one (`pa` → Gurmukhi, `ku` → Kurmanji).
     * A language that is not shipped passes through and falls back to English resources at
     * runtime — never dropped, so the preference survives a downgrade.
     * Pure — covered by `LocaleHelperTest`.
     */
    fun normalizeTag(tag: String): String = Languages.canonicalTag(tag)

    /** System locales must ignore the process default changed by [wrap]. */
    fun effectiveLanguageTag(
        context: Context,
        storedTag: String = AppearanceStore.languageTag(context),
    ): String = effectiveLanguageTag(
        storedTag = storedTag,
        systemTag = LocaleManagerCompat.getSystemLocales(context)[0]?.toLanguageTag().orEmpty(),
    )

    /**
     * The tag whose resources the UI shows: the explicit choice when there is one, otherwise
     * the system language folded onto a shipped standard. An unsupported system language
     * resolves to the empty string, which means English (the default table).
     */
    internal fun effectiveLanguageTag(storedTag: String, systemTag: String): String {
        val stored = normalizeTag(storedTag)
        if (stored.isNotEmpty()) return stored
        val system = normalizeTag(systemTag)
        return if (Languages.isShipped(system)) system else ""
    }

    /**
     * Wraps [base] in the saved language.
     *
     * The locale is built from the canonical tag, so a `zh`/`pt`/`pa` choice resolves the
     * language-only resource table; only the script matters for direction (`ar`, `ur`,
     * `ckb`, `pa-Arab`). Setting [Locale.setDefault] also switches the *language*, never the
     * user's regional format choice beyond what a language implies — the app never overrides
     * their number, date or measurement settings.
     */
    fun wrap(base: Context): Context {
        val tag = normalizeTag(AppearanceStore.languageTag(base))
        if (tag.isEmpty() || !Languages.isShipped(tag)) return base
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
        }
        return base.createConfigurationContext(config)
    }

    /**
     * Relaunches the app from its launcher intent and ends this process, so the next
     * process resolves every resource — activity strings, cached ViewModel strings,
     * engine state, services and notification channels — in the newly picked language.
     *
     * [restoreRoute] is the destination the relaunched Activity should restore, so a language
     * change made inside `Settings → Language` lands back on that screen (with `Settings` and the
     * dashboard underneath it) instead of dropping the user on the dashboard. Null keeps the
     * normal start destination — the onboarding flow, for instance, restores its own draft step.
     */
    fun restartApp(context: Context, restoreRoute: String? = null) {
        val launch = runCatching {
            context.packageManager.getLaunchIntentForPackage(context.packageName)
        }.getOrNull()
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            // Marks the launch as ours, so it does not count as a real launch and cannot
            // re-show the support/What's-New dialogs or the startup screen.
            launch.putExtra(EXTRA_LANGUAGE_RESTART, true)
            if (restoreRoute != null) launch.putExtra(EXTRA_RESTORE_ROUTE, restoreRoute)
            ignoreFailure { context.startActivity(launch) }
        }
        Runtime.getRuntime().exit(0)
    }

    /** True when this Activity start is the restart [restartApp] performs for a language change. */
    fun isLanguageRestart(intent: Intent?): Boolean =
        intent?.getBooleanExtra(EXTRA_LANGUAGE_RESTART, false) == true

    /**
     * Reads and consumes the one-shot restore route carried by a language restart.
     *
     * The extra is removed as it is read: a rotation, a re-entry or an `onNewIntent` must never
     * re-open the language screen. Returns null when there is nothing to restore.
     */
    fun consumeRestoreRoute(intent: Intent?): String? {
        val route = intent?.getStringExtra(EXTRA_RESTORE_ROUTE) ?: return null
        intent.removeExtra(EXTRA_RESTORE_ROUTE)
        return route
    }

    const val EXTRA_LANGUAGE_RESTART = "com.catsmoker.app.extra.LANGUAGE_RESTART"
    const val EXTRA_RESTORE_ROUTE = "com.catsmoker.app.extra.RESTORE_ROUTE"
}
