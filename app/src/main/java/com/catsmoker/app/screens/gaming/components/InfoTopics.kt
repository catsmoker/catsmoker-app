package com.catsmoker.app.screens.gaming.components

import com.catsmoker.app.R

import androidx.annotation.StringRes
import com.catsmoker.app.screens.gaming.automation.automationExample
import com.catsmoker.app.screens.gaming.network.DnsFeature
import com.catsmoker.app.ui.components.InfoSection
import com.catsmoker.app.ui.components.InfoText
import com.catsmoker.app.ui.components.InfoTone
import com.catsmoker.app.ui.components.InfoTopic

/**
 * The single home of every question-and-answer explainer in Gaming Tools.
 *
 * These are the same sentences the old inline accordions showed, kept word for word; only their
 * container changed. Each feature owns one [InfoTopic], so a feature with several questions still
 * renders one [com.catsmoker.app.ui.components.InfoButton] and opens one sheet.
 *
 * Text is stored as string-resource ids and resolved at composition. Nothing here caches a
 * translated string, so switching the app language repaints the sheet in the new language.
 *
 * Sections are marked [InfoTone.Caution] only where the copy is about a cost, risk or safety
 * limit. That tone drives the amber warning triangle; the wording itself never changes.
 */
object InfoTopics {

    // ---------------------------------------------------------------------------------------------
    // Gaming Mode
    // ---------------------------------------------------------------------------------------------

    /** Gaming Mode's activation, snapshot and honest-refusal account. */
    val gamingMode = InfoTopic(
        name = InfoText.Res(R.string.gt_gm_title),
        sections = listOf(
            section(
                R.string.gt_gm_what_title,
                R.string.gt_gm_what_1,
                R.string.gt_gm_what_2,
                R.string.gt_gm_what_3
            )
        )
    )

    /** The standalone fixed-performance switch and when not to leave it on. */
    val fixedPerformance = InfoTopic(
        name = InfoText.Res(R.string.gt_fp_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_fp_what_1,
                R.string.gt_fp_what_2,
                R.string.gt_fp_what_3
            ),
            section(
                R.string.gt_fp_should_title,
                R.string.gt_fp_should_1,
                R.string.gt_fp_should_2,
                R.string.gt_fp_should_3,
                tone = InfoTone.Caution
            )
        )
    )

    /** The keep-running exception list inside the Gaming Mode card. */
    val keepRunning = InfoTopic(
        name = InfoText.Res(R.string.gt_keep_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_keep_what_1,
                R.string.gt_keep_what_2
            )
        )
    )

    /** The extra freeze list inside the Gaming Mode card. */
    val extraSuspend = InfoTopic(
        name = InfoText.Res(R.string.gt_suspend_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_suspend_what_1,
                R.string.gt_suspend_what_2
            )
        )
    )

    // ---------------------------------------------------------------------------------------------
    // Performance
    // ---------------------------------------------------------------------------------------------

    /** Volume boost: what it does and the hearing/quality cost. */
    val boost = InfoTopic(
        name = InfoText.Res(R.string.gt_tool_sound_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_boost_what_1,
                R.string.gt_boost_what_2
            ),
            section(
                R.string.gt_boost_safe_title,
                R.string.gt_boost_safe_1,
                R.string.gt_boost_safe_2,
                tone = InfoTone.Caution
            )
        )
    )

    /** ART pre-compilation: what it buys, what it costs, and why there is only one mode. */
    val appBooster = InfoTopic(
        name = InfoText.Res(R.string.gt_tool_booster_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_booster_what_1,
                R.string.gt_booster_what_2,
                R.string.gt_booster_what_3
            ),
            section(
                R.string.gt_booster_cost_title,
                R.string.gt_booster_cost_1,
                R.string.gt_booster_cost_2,
                R.string.gt_booster_cost_3,
                tone = InfoTone.Caution
            ),
            section(
                R.string.gt_booster_why_title,
                R.string.gt_booster_why_1,
                R.string.gt_booster_why_2,
                R.string.gt_booster_why_3
            )
        )
    )

    /** Animation-speed rows in Developer Options. */
    val animationScales = InfoTopic(
        name = InfoText.Res(R.string.gt_dev_anim),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_dev_anim_what_1,
                R.string.gt_dev_anim_what_2
            )
        )
    )

    /** "Keep fewer apps in memory" switch. */
    val keepFewerApps = InfoTopic(
        name = InfoText.Res(R.string.gt_dev_keep_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_dev_keep_1,
                R.string.gt_dev_keep_2
            )
        )
    )

    /** "Close apps as soon as you leave" switch. */
    val closeOnLeave = InfoTopic(
        name = InfoText.Res(R.string.gt_dev_close_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_dev_close_1,
                R.string.gt_dev_close_2
            )
        )
    )

    /** Peak-refresh-rate switch that Android only exposes on its own screen. */
    val peakRefresh = InfoTopic(
        name = InfoText.Res(R.string.gt_dev_peak),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_dev_peak_1,
                R.string.gt_dev_peak_2
            )
        )
    )

    /** Game default-frame-rate switch that Android only exposes on its own screen. */
    val gameDefaultFrameRate = InfoTopic(
        name = InfoText.Res(R.string.gt_dev_game_speed),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_dev_game_speed_1,
                R.string.gt_dev_game_speed_2
            )
        )
    )

    /** Per-game graphics-driver choice. */
    val angleDriver = InfoTopic(
        name = InfoText.Res(R.string.gt_angle_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_graphics_layers,
                R.string.gt_angle_1,
                R.string.gt_angle_2
            )
        )
    )

    // ---------------------------------------------------------------------------------------------
    // Graphics
    // ---------------------------------------------------------------------------------------------

    /**
     * Screen resolution, its safety account, and how the three graphics layers stack.
     *
     * Graphics is three independent layers (F11): this card's display override, the render-scale
     * subsection (per-game internal rendering), and the ANGLE driver table. Stating the stack here
     * keeps a lower resolution from reading as a device-wide performance cap.
     *
     * [source] is the already-resolved name of where the real screen size came from ("your phone",
     * or the reader that reported it). The old accordion formatted the same value into the third
     * safety line, so the sentence stays identical.
     */
    fun resolution(source: String): InfoTopic = InfoTopic(
        name = InfoText.Res(R.string.gt_tool_screen_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_res_what_1,
                R.string.gt_res_what_2,
                R.string.gt_res_what_3
            ),
            InfoSection(
                title = InfoText.Res(R.string.gt_res_safe_title),
                paragraphs = listOf(
                    InfoText.Res(R.string.gt_res_safe_1),
                    InfoText.Res(R.string.gt_res_safe_2),
                    InfoText.Formatted(R.string.gt_res_safe_3, listOf(source))
                ),
                tone = InfoTone.Caution
            ),
            section(
                R.string.gt_graphics_layers_title,
                R.string.gt_graphics_layers
            )
        )
    )

    /**
     * The active-profile selector pinned above every section.
     *
     * It answers the one question the selector itself cannot show: switching a profile changes what
     * the sections below are *editing*, not what the device is doing. Without that, a tap on a game
     * reads as "apply this now".
     */
    val profile = InfoTopic(
        name = InfoText.Res(R.string.gt_profile_info_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_profile_info_what
            )
        )
    )

    // ---------------------------------------------------------------------------------------------
    // Automation
    // ---------------------------------------------------------------------------------------------

    /**
     * Automation (secret key, broadcast receiver, launcher shortcuts).
     *
     * The key *is* the trust model — anything that holds it can prepare or restore a profile — so
     * the sheet leads with that rather than with the extra names, and carries it as a caution so
     * the header shows the warning glyph instead of a plain question mark.
     */
    val automation = InfoTopic(
        name = InfoText.Res(R.string.gt_automation_advanced_sub),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_automation_info_what
            ),
            section(
                R.string.gt_automation_limits_title,
                R.string.gt_automation_key_help,
                R.string.gt_automation_info_limits,
                tone = InfoTone.Caution
            )
        )
    )

    /**
     * How one integration target sends a request.
     *
     * [integration] is the picker's index (0 Tasker, 1 MacroDroid, 2 ADB, 3 shortcuts) and is
     * resolved through [automationHelpRes], so the sheet and the template printed under it cannot
     * describe two different wire formats. The example is a literal because it names a package the
     * catalog cannot know in advance — and it always carries the `TOKEN` placeholder, never a key.
     */
    fun automationConnect(integration: Int, pkg: String?): InfoTopic = InfoTopic(
        name = InfoText.Res(R.string.gt_automation_integrations),
        sections = listOf(
            InfoSection(
                title = InfoText.Res(R.string.gt_explainer_what),
                paragraphs = listOf(
                    InfoText.Res(automationHelpRes(integration))
                )
            ),
            InfoSection(
                title = InfoText.Res(R.string.gt_automation_details),
                paragraphs = listOf(
                    InfoText.Literal(automationExample(integration, pkg))
                )
            ),
            InfoSection(
                title = InfoText.Res(R.string.gt_automation_limits_title),
                paragraphs = listOf(
                    InfoText.Res(R.string.gt_automation_background_simple),
                    InfoText.Res(R.string.gt_automation_info_delivery)
                ),
                tone = InfoTone.Caution
            )
        )
    )

    /** The one explanation that belongs to [integration], kept as an id so a language switch repaints it. */
    private fun automationHelpRes(integration: Int): Int = when (integration) {
        0 -> R.string.gt_automation_tasker_help
        1 -> R.string.gt_automation_macro_help
        2 -> R.string.gt_automation_adb_help
        else -> R.string.gt_automation_shortcut_help
    }

    // ---------------------------------------------------------------------------------------------
    // Focus & network
    // ---------------------------------------------------------------------------------------------
    /**
     * Private DNS: the two standing questions, plus the selected provider's own note.
     *
     * [provider] is non-null only when the device is actually in provider mode, so the extra section
     * appears exactly when the old inline "About …" explainer did.
     */
    fun dns(provider: DnsFeature.Provider?): InfoTopic {
        val sections = mutableListOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_dns_what_1,
                R.string.gt_dns_what_2,
                R.string.gt_dns_what_3
            ),
            section(
                R.string.gt_dns_ping_title,
                R.string.gt_dns_ping_1,
                R.string.gt_dns_ping_2,
                R.string.gt_dns_ping_3,
                // What the number under a provider actually is: a ping to its published address,
                // measured from this phone — not a lookup and not the game's own latency.
                R.string.gt_dns_latency_1
            )
        )
        if (provider != null) {
            sections += InfoSection(
                title = InfoText.Formatted(R.string.gt_dns_about, listOf(provider.label)),
                paragraphs = listOf(
                    InfoText.Res(provider.noteRes()),
                    InfoText.Formatted(
                        R.string.gt_dns_about_proof,
                        listOf(provider.addresses.joinToString())
                    )
                )
            )
        }
        return InfoTopic(
            name = InfoText.Res(R.string.gt_tool_dns_title),
            sections = sections
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Background apps & memory
    // ---------------------------------------------------------------------------------------------

    /** Auto Force Stop: behaviour, the two grants, and the cost of closing every app. */
    val autoForceStop = InfoTopic(
        name = InfoText.Res(R.string.gt_tool_afs_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_afs_what_1,
                R.string.gt_afs_what_2,
                R.string.gt_afs_what_3
            ),
            section(
                R.string.gt_afs_perm_title,
                R.string.gt_afs_perm_1,
                R.string.gt_afs_perm_2,
                R.string.gt_afs_perm_3
            ),
            section(
                R.string.gt_afs_should_title,
                R.string.gt_afs_should_1,
                R.string.gt_afs_should_2,
                R.string.gt_afs_should_3,
                tone = InfoTone.Caution
            )
        )
    )

    /** Storage cleaner: what it deletes, and which rows are the stronger ones. */
    val cleaning = InfoTopic(
        name = InfoText.Res(R.string.gt_tool_cleaner_title),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_cleaner_what_1,
                R.string.gt_cleaner_what_2,
                R.string.gt_cleaner_what_3
            ),
            section(
                R.string.gt_cleaner_safe_title,
                R.string.gt_cleaner_safe_1,
                R.string.gt_cleaner_safe_2,
                R.string.gt_cleaner_safe_3,
                tone = InfoTone.Caution
            )
        )
    )

    /**
     * Game cache preload: the opt-in experiment that reads game files into the page cache.
     *
     * Its access and limit paragraphs live here rather than on the card, so an experiment starts
     * behind one icon instead of a wall of caveats above its switch. Both are caution-toned: the
     * feature grants file read access and promises no speed-up.
     */
    val cachePreload = InfoTopic(
        name = InfoText.Res(R.string.gt_cache_experiment),
        sections = listOf(
            section(
                R.string.gt_explainer_what,
                R.string.gt_cache_intro
            ),
            section(
                R.string.gt_cache_permissions_title,
                R.string.gt_cache_permissions,
                tone = InfoTone.Caution
            ),
            section(
                R.string.gt_cache_limits_title,
                R.string.gt_cache_limits,
                tone = InfoTone.Caution
            )
        )
    )

    /** The cleaner's scheduled sweep. */
    val cleaningSchedule = InfoTopic(
        name = InfoText.Res(R.string.gt_booster_schedule),
        sections = listOf(
            section(
                R.string.gt_booster_sched_what_title,
                R.string.gt_cleaner_sched_1,
                R.string.gt_cleaner_sched_2,
                R.string.gt_cleaner_sched_3
            )
        )
    )

    /** The dexopt sweep's scheduled run. */
    val dexoptSchedule = InfoTopic(
        name = InfoText.Res(R.string.gt_booster_schedule),
        sections = listOf(
            section(
                R.string.gt_booster_sched_what_title,
                R.string.gt_booster_sched_1,
                R.string.gt_booster_sched_2,
                R.string.gt_booster_sched_3,
                R.string.gt_booster_sched_4
            )
        )
    )

    // ---------------------------------------------------------------------------------------------
    // File Engineering — PUBG Mobile profiles
    // ---------------------------------------------------------------------------------------------

    /**
     * What each PUBG Mobile profile writes, and what the game rewrote in the measured run.
     *
     * One button carries the whole explanation the profile card used to hide behind a preview
     * panel: the exact files and keys each option touches, and the lobby result with Shizuku only.
     */
    val pubgProfiles = InfoTopic(
        name = InfoText.Res(R.string.gf_pubg_info_name),
        sections = listOf(
            section(
                R.string.gf_pubg_info_q,
                R.string.gf_pubg_info_p1,
                R.string.gf_pubg_info_p2,
                R.string.gf_pubg_info_p3,
                R.string.gf_pubg_info_p4,
                R.string.gf_pubg_info_p5
            )
        )
    )

    /**
     * The inline save editor: what it changes in the user's own save, and the measured fact that
     * the game rewrites those same fields at launch.
     *
     * [fileLabel] is the game's file name, substituted into the copy that names it.
     */
    fun pubgSaveEditor(fileLabel: String) = InfoTopic(
        name = InfoText.Res(R.string.gf_save_editor),
        sections = listOf(
            InfoSection(
                title = InfoText.Res(R.string.gf_save_info_q),
                paragraphs = listOf(
                    InfoText.Formatted(R.string.gf_save_editor_desc, listOf(fileLabel)),
                    InfoText.Res(R.string.gf_pubg_info_p5)
                )
            )
        )
    )

    // ---------------------------------------------------------------------------------------------
    // Builders
    // ---------------------------------------------------------------------------------------------

    internal fun section(
        @StringRes title: Int,
        vararg paragraphs: Int,
        tone: InfoTone = InfoTone.Neutral
    ): InfoSection = InfoSection(
        title = InfoText.Res(title),
        paragraphs = paragraphs.map { InfoText.Res(it) },
        tone = tone
    )

    /** The localized provider note, keyed by id; hostnames/addresses stay verbatim. */
    @StringRes
    private fun DnsFeature.Provider.noteRes(): Int = when (id) {
        "google" -> R.string.gt_dns_note_google
        "quad9" -> R.string.gt_dns_note_quad9
        "adguard" -> R.string.gt_dns_note_adguard
        else -> R.string.gt_dns_note_cloudflare
    }
}
