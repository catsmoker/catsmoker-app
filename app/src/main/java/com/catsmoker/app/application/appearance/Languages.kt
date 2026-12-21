package com.catsmoker.app.application.appearance

import java.util.Locale

/**
 * One shipped language standard — the unit the language picker offers and the unit a
 * resource table is maintained for.
 *
 * [tag] is the canonical BCP 47 identifier and doubles as the `values-*` qualifier: a bare
 * language subtag (`pt`, `zh`, `hi`) whenever the standard form needs no region, with a
 * script subtag (`pa-Arab`) only where two writing systems of one language are both
 * shipped. Region subtags are deliberately absent: `pt-BR`, `es-MX`, `ar-SA` and `en-GB`
 * were separate tables that said (almost) the same thing.
 */
data class AppLanguage(
    /** Canonical BCP 47 tag; also the `values-*` qualifier after [resourceQualifier]. */
    val tag: String,
    /** Native name, shown as the primary label. Never translated. */
    val endonym: String,
    /** English name, used for search and as the secondary label. */
    val englishName: String,
    /**
     * The parent language when one language ships several standards or scripts
     * (Punjabi, Kurdish). Null for a single-standard language, which is the normal case.
     */
    val group: String? = null,
    /** Label that tells the variants of a [group] apart (`Gurmukhi`, `Sorani`). */
    val variantLabel: String? = null,
    /** The variant the parent language name resolves to when no script is given. */
    val primaryVariant: Boolean = false,
    /**
     * Tags that used to mean this language — older builds, OS region locales and colloquial
     * identifiers. Used for preference migration and for picker search, so a user who types
     * `pt-BR` or `ar-EG` still lands on the consolidated entry.
     */
    val legacyTags: List<String> = emptyList(),
    /**
     * Readable country and variety names a user may type instead of a tag: `Egypt` for
     * Arabic, `Brazil` for Portuguese, `Gurmukhi` or `Pakistan` for Punjabi. Nobody types a
     * region code, and the consolidation makes people look for the country they came from,
     * so the search has to understand both.
     */
    val hints: List<String> = emptyList(),
) {
    /** `values-<qualifier>` directory suffix that backs this language. */
    val resourceQualifier: String
        get() {
            if (!tag.contains('-')) return tag
            val parts = tag.split('-')
            val language = parts[0]
            val script = parts.getOrNull(1)
            return if (script == null) language else "b+$language+$script"
        }

    /** Searchable haystack: endonym, English name, tags, parent language and hints. */
    internal val searchText: String
        get() = buildString {
            append(endonym).append(' ').append(englishName).append(' ').append(tag).append(' ')
            group?.let { append(it).append(' ') }
            variantLabel?.let { append(it).append(' ') }
            legacyTags.forEach { append(it).append(' ') }
            hints.forEach { append(it).append(' ') }
        }.lowercase(Locale.ROOT)

    internal val sortName: String get() = (group ?: englishName).lowercase(Locale.ROOT)
    internal val sortVariant: Int get() = if (primaryVariant || variantLabel == null) 0 else 1
}

/**
 * The language policy of CatSmoker, as data.
 *
 * The rule the catalog encodes: **one entry per language standard, not per country.** An
 * internationally recognized standard form wins; where none exists, the standard of the
 * most widely spoken country is used and speakers elsewhere are served by that one table.
 * A language therefore appears twice only when two writing systems or two mutually
 * unintelligible standards are both shipped (Punjabi Gurmukhi/Shahmukhi, Kurdish
 * Kurmanji/Sorani) — those are separate tables, not regions.
 *
 * Picked standards (see `docs/TRANSLATION.md` for the reasoning and the speaker figures
 * behind the population-based fallbacks):
 * - English: International English, consistent American spelling.
 * - Arabic: Modern Standard Arabic (Fusha) — never a regional dialect.
 * - Spanish: neutral international Spanish (no `vosotros`, no country slang).
 * - Portuguese: Brazilian-based neutral Portuguese (Brazil has ~3x the speakers of Portugal).
 * - Chinese: Simplified (`zh`), the form used by the largest share of readers.
 * - Tachelhit: Moroccan Tashelhit (Shilha) in Arabic script (`shi-Arab`), read right to left.
 *   Chosen over Standard Moroccan Amazigh in Tifinagh: Tachelhit is the language the app's
 *   Amazigh-speaking users actually named, and Arabic script is what its readers use daily.
 * - Uzbek and Azerbaijani: Latin script; Kazakh: Cyrillic script.
 * - Bengali: one shared written standard (`bn`), not a Bangladesh/India split.
 * - Malay and Indonesian stay separate: related, but separate standards and separate
 *   national languages.
 *
 * **Do not add French.** The exclusion is a standing product decision, not an omission: no
 * `fr` entry, no `values-fr` table, no French row in the picker. `LanguagesTest` fails the
 * build if one reappears, and a stored `fr`/`fr-CA` preference resolves to English instead.
 *
 * Nothing here is region-dependent: there is no `en-GB` or `pt-PT` entry to maintain.
 *
 * Shipping is a separate fact from policy: [shipped] intersects this catalog with the
 * `values-*` tables the build actually contains, and only that list reaches the picker or the
 * OS language settings. A language can be planned here (policy, hints, legacy tags) without a
 * table landing yet; offering it before its table exists would just render English.
 */
object Languages {

    /** English is both the default table and the fallback for untranslated keys. */
    val DEFAULT: AppLanguage = AppLanguage(
        tag = "en",
        endonym = "English",
        englishName = "English",
        primaryVariant = true,
        legacyTags = listOf(
            "en-US", "en-GB", "en-AU", "en-CA", "en-IE", "en-IN", "en-NZ", "en-ZA", "en-001"
        ),
        hints = listOf(
            "United States", "USA", "America", "United Kingdom", "Britain", "Australia",
            "Canada", "Ireland"
        )
    )

    /**
     * Every entry, sorted by parent English name so a grouped language keeps its variants
     * adjacent. This is the *policy* list, not the picker: [shipped] is what the UI offers.
     */
    val all: List<AppLanguage> = listOf(
        DEFAULT,
        AppLanguage(
            tag = "ar",
            endonym = "العربية",
            englishName = "Arabic",
            legacyTags = listOf(
                "ar-MA", "ar-EG", "ar-SA", "ar-IQ", "ar-AE", "ar-DZ", "ar-TN", "ar-LY", "ar-JO",
                "ar-SY", "ar-LB", "ar-KW", "ar-QA", "ar-BH", "ar-OM", "ar-YE", "ar-SD", "ar-PS",
                "ar-001",
            ),
            hints = listOf(
                "Egypt", "Morocco", "Saudi Arabia", "Iraq", "Emirates", "Algeria", "Tunisia",
                "Jordan", "Lebanon", "Syria",
            )
        ),
        AppLanguage(
            tag = "az",
            endonym = "Azərbaycanca",
            englishName = "Azerbaijani",
            legacyTags = listOf(
                "az-AZ", "az-Latn", "az-Latn-AZ",
            ),
            hints = listOf(
                "Azerbaijan",
            )
        ),
        AppLanguage(
            tag = "be",
            endonym = "Беларуская",
            englishName = "Belarusian",
            legacyTags = listOf(
                "be-BY",
            ),
            hints = listOf(
                "Belarus",
            )
        ),
        AppLanguage(
            tag = "bn",
            endonym = "বাংলা",
            englishName = "Bengali",
            legacyTags = listOf(
                "bn-BD", "bn-IN",
            ),
            hints = listOf(
                "Bangladesh", "India", "West Bengal",
            )
        ),
        AppLanguage(
            tag = "my",
            endonym = "မြန်မာ",
            englishName = "Burmese",
            legacyTags = listOf(
                "my-MM",
            ),
            hints = listOf(
                "Myanmar", "Burma",
            )
        ),
        AppLanguage(
            tag = "zh",
            endonym = "中文（简体）",
            englishName = "Chinese (Simplified)",
            group = "Chinese",
            variantLabel = "Simplified",
            primaryVariant = true,
            legacyTags = listOf(
                "zh-CN", "zh-SG", "zh-MY", "zh-Hans", "zh-Hans-CN", "zh-Hans-SG",
            ),
            hints = listOf(
                "China", "Singapore", "Mandarin", "Simplified", "简体",
            )
        ),
        AppLanguage(
            tag = "zh-Hant",
            endonym = "中文（繁體）",
            englishName = "Chinese (Traditional)",
            group = "Chinese",
            variantLabel = "Traditional",
            legacyTags = listOf(
                "zh-TW", "zh-HK", "zh-MO", "zh-Hant-TW", "zh-Hant-HK", "zh-Hant-MO",
            ),
            hints = listOf(
                "Taiwan", "Hong Kong", "Macau", "Traditional", "繁體", "繁体",
            )
        ),
        AppLanguage(
            tag = "da",
            endonym = "Dansk",
            englishName = "Danish",
            legacyTags = listOf(
                "da-DK",
            ),
            hints = listOf(
                "Denmark",
            )
        ),
        AppLanguage(
            tag = "nl",
            endonym = "Nederlands",
            englishName = "Dutch",
            legacyTags = listOf(
                "nl-NL", "nl-BE",
            ),
            hints = listOf(
                "Netherlands", "Belgium", "Flanders",
            )
        ),
        AppLanguage(
            tag = "fil",
            endonym = "Filipino",
            englishName = "Filipino",
            legacyTags = listOf(
                "fil-PH", "tl", "tl-PH",
            ),
            hints = listOf(
                "Philippines", "Tagalog",
            )
        ),
        AppLanguage(
            tag = "de",
            endonym = "Deutsch",
            englishName = "German",
            legacyTags = listOf(
                "de-DE", "de-AT", "de-CH", "de-LI",
            ),
            hints = listOf(
                "Germany", "Austria", "Switzerland",
            )
        ),
        AppLanguage(
            tag = "hi",
            endonym = "हिन्दी",
            englishName = "Hindi",
            legacyTags = listOf(
                "hi-IN",
            ),
            hints = listOf(
                "India",
            )
        ),
        AppLanguage(
            tag = "in",
            endonym = "Bahasa Indonesia",
            englishName = "Indonesian",
            legacyTags = listOf(
                "id", "id-ID", "in-ID",
            ),
            hints = listOf(
                "Indonesia",
            )
        ),
        AppLanguage(
            tag = "it",
            endonym = "Italiano",
            englishName = "Italian",
            legacyTags = listOf(
                "it-IT", "it-CH", "it-SM",
            ),
            hints = listOf(
                "Italy",
            )
        ),
        AppLanguage(
            tag = "ja",
            endonym = "日本語",
            englishName = "Japanese",
            legacyTags = listOf(
                "ja-JP",
            ),
            hints = listOf(
                "Japan",
            )
        ),
        AppLanguage(
            tag = "kk",
            endonym = "Қазақша",
            englishName = "Kazakh",
            legacyTags = listOf(
                "kk-KZ", "kk-Cyrl", "kk-Cyrl-KZ",
            ),
            hints = listOf(
                "Kazakhstan",
            )
        ),
        AppLanguage(
            tag = "ko",
            endonym = "한국어",
            englishName = "Korean",
            legacyTags = listOf(
                "ko-KR", "ko-KP", "kor",
            ),
            hints = listOf(
                "Korea", "South Korea",
            )
        ),
        AppLanguage(
            tag = "ku",
            endonym = "Kurdî",
            englishName = "Kurdish (Kurmanji)",
            group = "Kurdish",
            variantLabel = "Kurmanji",
            primaryVariant = true,
            legacyTags = listOf(
                "ku-TR", "ku-Latn", "ku-Latn-TR", "kmr",
            ),
            hints = listOf(
                "Kurmanji", "Turkey", "Syria", "Armenia",
            )
        ),
        AppLanguage(
            tag = "ckb",
            endonym = "کوردیی ناوەندی",
            englishName = "Kurdish (Sorani)",
            group = "Kurdish",
            variantLabel = "Sorani",
            // A different script and a different standard: Sorani is not readable to
            //             most Kurmanji speakers, so it stays a table of its own rather than a region.
            legacyTags = listOf(
                "ckb-IQ", "ckb-IR", "ku-Arab", "ku-Arab-IQ",
            ),
            hints = listOf(
                "Sorani", "Iraq", "Iran",
            )
        ),
        AppLanguage(
            tag = "ms",
            endonym = "Bahasa Melayu",
            englishName = "Malay",
            legacyTags = listOf(
                "ms-MY", "ms-SG", "ms-BN",
            ),
            hints = listOf(
                "Malaysia", "Brunei", "Singapore",
            )
        ),
        AppLanguage(
            tag = "fa",
            endonym = "فارسی",
            englishName = "Persian",
            // Iranian Standard Persian in the Perso-Arabic script, read right to left. The
            // variant an Afghan or Tajik reader types (Dari, Tajik) still resolves here.
            legacyTags = listOf(
                "fa-IR", "fa-AF",
            ),
            hints = listOf(
                "Iran", "Farsi", "Persian",
            )
        ),
        AppLanguage(
            tag = "pl",
            endonym = "Polski",
            englishName = "Polish",
            legacyTags = listOf(
                "pl-PL",
            ),
            hints = listOf(
                "Poland",
            )
        ),
        AppLanguage(
            tag = "pa",
            endonym = "ਪੰਜਾਬੀ",
            englishName = "Punjabi (Gurmukhi)",
            group = "Punjabi",
            variantLabel = "Gurmukhi",
            primaryVariant = true,
            legacyTags = listOf(
                "pa-IN", "pa-Guru", "pa-Guru-IN",
            ),
            hints = listOf(
                "Gurmukhi", "India", "Punjab",
            )
        ),
        AppLanguage(
            tag = "pa-Arab",
            endonym = "پنجابی",
            englishName = "Punjabi (Shahmukhi)",
            group = "Punjabi",
            variantLabel = "Shahmukhi",
            legacyTags = listOf(
                "pa-PK", "pa-Arab-PK",
            ),
            hints = listOf(
                "Shahmukhi", "Pakistan", "Punjab",
            )
        ),
        AppLanguage(
            tag = "pt",
            endonym = "Português",
            englishName = "Portuguese",
            // Brazilian-based neutral Portuguese: Brazil has about three times the speakers
            //             of Portugal, and neither variety is hard for the other to read.
            legacyTags = listOf(
                "pt-BR", "pt-PT", "pt-AO", "pt-MZ", "pt-419",
            ),
            hints = listOf(
                "Brazil", "Portugal", "Angola", "Mozambique",
            )
        ),
        AppLanguage(
            tag = "ru",
            endonym = "Русский",
            englishName = "Russian",
            legacyTags = listOf(
                "ru-RU", "ru-KZ", "ru-BY", "ru-UA",
            ),
            hints = listOf(
                "Russia", "Kazakhstan", "Belarus",
            )
        ),
        AppLanguage(
            tag = "es",
            endonym = "Español",
            englishName = "Spanish",
            legacyTags = listOf(
                "es-ES", "es-MX", "es-CO", "es-AR", "es-CL", "es-PE", "es-VE", "es-US", "es-UY",
                "es-EC", "es-BO", "es-CR", "es-CU", "es-DO", "es-GT", "es-HN", "es-NI", "es-PA",
                "es-PY", "es-PR", "es-SV", "es-419",
            ),
            hints = listOf(
                "Spain", "Mexico", "Colombia", "Argentina", "Chile", "Peru", "Venezuela",
                "Latin America",
            )
        ),
        AppLanguage(
            tag = "sv",
            endonym = "Svenska",
            englishName = "Swedish",
            legacyTags = listOf(
                "sv-SE", "sv-FI",
            ),
            hints = listOf(
                "Sweden", "Finland",
            )
        ),
        AppLanguage(
            tag = "th",
            endonym = "ไทย",
            englishName = "Thai",
            legacyTags = listOf(
                "th-TH",
            ),
            hints = listOf(
                "Thailand",
            )
        ),
        AppLanguage(
            tag = "tr",
            endonym = "Türkçe",
            englishName = "Turkish",
            legacyTags = listOf(
                "tr-TR",
            ),
            hints = listOf(
                "Turkey",
            )
        ),
        AppLanguage(
            tag = "uk",
            endonym = "Українська",
            englishName = "Ukrainian",
            legacyTags = listOf(
                "uk-UA",
            ),
            hints = listOf(
                "Ukraine",
            )
        ),
        AppLanguage(
            tag = "ur",
            endonym = "اردو",
            englishName = "Urdu",
            legacyTags = listOf(
                "ur-PK", "ur-IN",
            ),
            hints = listOf(
                "Pakistan", "India",
            )
        ),
        AppLanguage(
            tag = "uz",
            endonym = "Oʻzbekcha",
            englishName = "Uzbek",
            // Latin script; Cyrillic-only readers fall back to it rather than to English.
            legacyTags = listOf(
                "uz-UZ", "uz-Latn", "uz-Latn-UZ", "uz-Cyrl", "uz-Cyrl-UZ",
            ),
            hints = listOf(
                "Uzbekistan",
            )
        ),
        AppLanguage(
            tag = "vi",
            endonym = "Tiếng Việt",
            englishName = "Vietnamese",
            legacyTags = listOf(
                "vi-VN",
            ),
            hints = listOf(
                "Vietnam",
            )
        ),
        AppLanguage(
            tag = "shi-Arab",
            endonym = "تاشلحيت",
            englishName = "Tachelhit",
            // Moroccan Tachelhit (Tashelhit / Shilha) written in Arabic script: the script its
            // speakers read, and the standard Souss variety rather than Darija or Fusha. The
            // `shi` language subtag makes the table independent of the script, so a future
            // Tifinagh or Latin table would be `shi-Tfng` / `shi-Latn` beside this one.
            legacyTags = listOf(
                "shi", "shi-MA", "shi-Tfng", "zgh", "zgh-MA", "tzm", "tzm-MA", "ber", "ber-MA",
            ),
            hints = listOf(
                "Tachelhit", "Tashelhit", "Tashlhit", "Shilha", "Souss", "Agadir",
                "Morocco", "Berber", "Amazigh", "Arabic script",
            )
        ),
    ).sortedWith(compareBy({ it.sortName }, { it.sortVariant }))

    /**
     * The standards this build actually has a `values-*` table for.
     *
     * The catalog below is the language *policy* — which standard each language would use — and
     * it stays larger than the translations. The picker may only offer what it can honour: a
     * row whose table does not exist renders English, so offering it is a broken promise.
     *
     * Keep this in step with the `values-*` directories under `app/src/main/res` (and with
     * `localeFilters` in `app/build.gradle.kts` and `xml/locales_config.xml`): adding a table
     * means adding its tag here, removing one means removing it here.
     */
    private val SHIPPED_TAGS: Set<String> = setOf(
        "en", // base table
        "ar",
        "de",
        "es",
        "fa", // values-fa
        "hi", // values-hi
        "in", // Indonesian, values-in
        "it", // values-it
        "ja",
        "ms", // Malay, values-ms
        "pl", // values-pl
        "ru",
        "th",
        "tr",
        "uk", // values-uk
        "vi",
        "ko",
        "pt", // values-pt-rBR
        "zh", // values-zh-rCN
        "zh-Hant", // values-b+zh+Hant
    )

    /** The entries the picker offers, in picker order. */
    val shipped: List<AppLanguage> = all.filter { it.tag in SHIPPED_TAGS }

    /** Every shipped tag, in picker order. */
    val tags: List<String> = shipped.map { it.tag }

    private val byCanonical: Map<String, AppLanguage> =
        all.associateBy { it.tag.lowercase(Locale.ROOT) }

    private val byLegacy: Map<String, AppLanguage> = buildMap {
        all.forEach { language ->
            language.legacyTags.forEach { put(it.lowercase(Locale.ROOT), language) }
        }
    }

    /** `values-*` qualifiers the build must keep, default table excluded. */
    val resourceQualifiers: Set<String> =
        (all.map { it.resourceQualifier } - DEFAULT.resourceQualifier).toSet()

    /** Exact match on a canonical tag (case-insensitive). */
    fun byTag(tag: String): AppLanguage? = byCanonical[tag.lowercase(Locale.ROOT)]

    /**
     * Resolves any tag — canonical, legacy, region-specific, script-qualified or a bare
     * language subtag — to the shipped standard that serves it, or null when the language
     * is not shipped.
     *
     * Resolution order: exact tag, then a known legacy tag, then the language subtag
     * (`ar-SA` → `ar`), then the script of a grouped language (`pa-Guru` → `pa`). A bare
     * subtag of a grouped language lands on its primary variant, which is the documented
     * default (Gurmukhi for Punjabi, Kurmanji for Kurdish).
     */
    fun resolve(tag: String): AppLanguage? {
        val clean = tag.trim().replace('_', '-')
        if (clean.isEmpty()) return null
        byCanonical[clean.lowercase(Locale.ROOT)]?.let { return it }
        byLegacy[clean.lowercase(Locale.ROOT)]?.let { return it }

        val parts = clean.split('-')
        val language = parts[0].lowercase(Locale.ROOT)
        val script = parts.drop(1)
            .firstOrNull { it.length == 4 && it.all(Char::isLetter) }
            ?.let { it[0].uppercaseChar() + it.substring(1).lowercase(Locale.ROOT) }

        val sameLanguage = all.filter { it.tag.substringBefore('-').lowercase(Locale.ROOT) == language }
        if (sameLanguage.isEmpty()) return null
        if (script != null) {
            sameLanguage.firstOrNull { it.tag.substringAfter('-', "") == script }?.let { return it }
        }
        return sameLanguage.firstOrNull { it.primaryVariant }
            ?: sameLanguage.minByOrNull { it.tag.length }
    }

    /**
     * Canonical preference tag for [tag], or the empty string for "follow the system".
     *
     * A language that is not shipped returns its own tag unchanged: the stored preference
     * survives an app downgrade instead of silently resetting to English.
     */
    fun canonicalTag(tag: String): String {
        if (tag.isBlank()) return ""
        return resolve(tag)?.tag ?: tag.trim().replace('_', '-')
    }

    /** True when [tag] names a language this build ships resources for. */
    fun isShipped(tag: String): Boolean = resolve(tag)?.let { it.tag in SHIPPED_TAGS } == true

    /**
     * Picker search. Matches the native name, the English name, the tag itself, the parent
     * language, a country or variety name and legacy identifiers such as `pt-BR` or `Egypt`,
     * so a user who knows only their old region still finds the consolidated entry.
     *
     * Only languages this build has a table for are offered; a search for a translated-in-
     * policy-but-not-shipped language (German, Danish, …) deliberately comes back empty
     * rather than leading to an English UI.
     */
    fun search(query: String): List<AppLanguage> {
        val needle = query.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return shipped
        return shipped.filter { it.searchText.contains(needle) }
    }
}

/**
 * Secondary line for a picker row: the writing system or standard when the language ships
 * more than one, otherwise the English name — which is what makes an unfamiliar script
 * searchable and recognizable.
 *
 * A split language names its own standard on its own row; it is never given a parent
 * heading, which read as a second, competing entry.
 */
fun AppLanguage.secondaryLabel(): String = variantLabel ?: englishName
