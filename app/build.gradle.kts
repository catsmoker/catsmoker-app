import java.util.Properties
import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.BuildConfigField
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.hilt.android)
    // Firebase (google-services.json, project catsmoker-5b6c6, gitignored).
    // Shared configuration; Analytics startup is explicit and consent-gated.
    alias(libs.plugins.google.services)
}

val appFunctionMetadataFileName = "catsmoker_app_function_service.xml"

// Keep signing and production ad IDs local. An ordinary release build without
// these credentials uses AGP's debug signing config and must also use test ads.
val signingProps = Properties()
val signingPropsFile = rootProject.file("signing.properties")
if (signingPropsFile.exists()) {
    signingPropsFile.inputStream().use { signingProps.load(it) }
}
val signingKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
// A value that still carries the template's CHANGE_ME placeholder is treated as unset, so
// an untouched signing.properties can never reach AGP as a half-filled signing config.
fun signingValue(key: String): String? =
    signingProps.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("CHANGE_ME") }
val hasReleaseSigning = signingKeys.all { signingValue(it) != null }
if (!hasReleaseSigning) {
    logger.warn("signing.properties missing or incomplete — release defaults to debug signing.")
}

// Android Studio's Generate Signed Bundle/APK wizard can override the DSL signer.
val injectedSigningKeys = listOf("store.file", "store.password", "key.alias", "key.password")
    .associateWith { providers.gradleProperty("android.injected.signing.$it") }
val injectedSigningComplete = injectedSigningKeys.values.all { !it.orNull.isNullOrBlank() }
val injectedReleaseStoreFile = injectedSigningKeys.getValue("store.file").orNull?.trim()
val injectedReleaseAlias = injectedSigningKeys.getValue("key.alias").orNull?.trim()
// The effective signer follows the same precedence AGP uses: complete injected signing first,
// then signing.properties. Every release guard and ad-ID decision reads these values so a
// debug-signed injected build cannot slip past a production-looking signing.properties.
val effectiveReleaseAlias = if (injectedSigningComplete) {
    injectedReleaseAlias
} else if (hasReleaseSigning) {
    signingValue("keyAlias")
} else {
    null
}
val effectiveReleaseStoreFile = if (injectedSigningComplete) {
    injectedReleaseStoreFile
} else if (hasReleaseSigning) {
    signingValue("storeFile")
} else {
    null
}
val releaseUsesProductionSigning =
    effectiveReleaseAlias != null && !effectiveReleaseAlias.equals("androiddebugkey", ignoreCase = true)
val allowDebugReleaseSigning =
    providers.gradleProperty("allowDebugReleaseSigning").orNull == "true"

fun releaseSigningProblems(allowDebugSigning: Boolean): List<String> = buildList {
    fun validate(source: String, alias: String?, storeFile: String?) {
        if (alias == null) {
            add("$source: keyAlias is missing")
        } else if (!allowDebugSigning && alias.equals("androiddebugkey", ignoreCase = true)) {
            add("$source: keyAlias is the debug key, not the upload key")
        }
        if (storeFile == null) {
            add("$source: storeFile is missing")
        } else if (!rootProject.file(storeFile).isFile) {
            add("$source: storeFile points at a file that does not exist: $storeFile")
        }
    }
    when {
        injectedSigningComplete -> validate(
            "Android Studio injected signing",
            effectiveReleaseAlias,
            effectiveReleaseStoreFile
        )
        hasReleaseSigning -> validate(
            "signing.properties",
            effectiveReleaseAlias,
            effectiveReleaseStoreFile
        )
        !allowDebugSigning -> add(
            "no production release signing is configured: supply Android Studio injected signing, " +
                "fill signing.properties, or pass -PallowDebugReleaseSigning=true for a full debug-signed release"
        )
    }
    if (!releaseUsesProductionSigning && !allowDebugSigning && isEmpty()) {
        add("release would be signed with the debug key, not a production upload key")
    }
}

val adsProperties = Properties()
val adsPropertiesFile = rootProject.file("local.properties")
if (adsPropertiesFile.exists()) {
    adsPropertiesFile.inputStream().use { adsProperties.load(it) }
}

// Real AdMob ad units live only in the git-ignored secrets.properties at the repo root
// (tracked template: secrets.properties.example). Play *release* builds compile these and
// fail fast when the file is absent or still holds Google's sample publisher; every debug
// build compiles Google's sample units regardless, so testing can never serve a real ad.
val secretsProperties = Properties()
val secretsPropertiesFile = rootProject.file("secrets.properties")
if (secretsPropertiesFile.exists()) {
    secretsPropertiesFile.inputStream().use { secretsProperties.load(it) }
}
fun secretProperty(key: String): String? =
    secretsProperties.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }

val GOOGLE_TEST_ADS_PUBLISHER = "3940256099942544"
val ADMOB_TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"
val ADMOB_TEST_BANNER_ID = "ca-app-pub-3940256099942544/6300978111"
// Keys a Play release build cannot do without. The Home placements inherit ADMOB_BANNER_ID.
val adMobReleaseKeys = listOf(
    "ADMOB_APP_ID", "ADMOB_BANNER_ID", "ADMOB_GAMING_TOOLS_BANNER_ID", "ADMOB_ABOUT_BANNER_ID",
)

// One ABI vocabulary shared with SelfUpdater's APK-asset matching via BuildConfig.
val shippedAbiQualifiers = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86", "armeabi", "mips")
val splitAbiQualifiers = listOf("arm64-v8a", "armeabi-v7a", "x86_64")

val requestedTaskNames = gradle.startParameter.taskNames.map { it.substringAfterLast(':') }
val requestedBundleTasks = requestedTaskNames.filter { name ->
    name == "bundle" || (name.startsWith("bundle") && name.getOrNull(6)?.isUpperCase() == true)
}
val requestedApkTasks = requestedTaskNames.filter { name ->
    name.startsWith("assemble") || name.startsWith("package")
}
if (requestedBundleTasks.isNotEmpty() && requestedApkTasks.isNotEmpty()) {
    throw GradleException(
        "Cannot combine bundle tasks (${requestedBundleTasks.joinToString(", ")}) with APK tasks " +
            "(${requestedApkTasks.joinToString(", ")}) in one command: AGP rejects ABI splits beside " +
            "a bundle. Run them in separate Gradle invocations."
    )
}

android {
    namespace = "com.catsmoker.app"
    compileSdk = 37
    compileSdkMinor = 2

    androidResources {
        // Only locales the app actually ships (see res/xml/locales_config.xml): strips the
        // dozens of transitive locales dragged in by material/ads/splashscreen/work.
        // Shrinking alone cannot do this. Qualifiers match res/values-* dirs exactly;
        // the in-app list is Languages.SHIPPED_TAGS, en-GB is a mirror.
        localeFilters += setOf(
            "en", "en-rGB", "ar", "de", "es", "fa", "hi", "in", "it", "ja", "ko", "ms", "pl",
            "pt-rBR", "ru", "th", "tr", "uk", "vi", "zh-rCN", "b+zh+Hant",
        )
    }

    bundle {
        language {
            // The in-app language picker can select a language outside the system locale list.
            enableSplit = false
        }
    }

    defaultConfig {
        applicationId = "com.catsmoker.app"
        minSdk = 27
        targetSdk = 37
        // versionCode 7: IFileService gained readFile/writeFile — the bump is what forces
        // Shizuku to restart the daemonized helper whose AIDL no longer matches (see the
        // ShellRunner KDoc). Shipped helpers keep serving the old AIDL until this moves.
        versionCode = 23
        versionName = "2.1.2"

        vectorDrawables {
            useSupportLibrary = true
        }

        // Nothing's Glyph Developer Kit API key, from the git-ignored local.properties.
        // Nothing stopped requiring it from Android 16, but the meta-data stays for the
        // Android 14/15 phones that still check it. The fallback is a dummy: registration
        // then simply fails and the LEDs stay dark, which is the same no-op as a
        // non-Nothing device — never a build failure.
        val nothingProps = Properties()
        val nothingPropsFile = project.rootProject.file("local.properties")
        if (nothingPropsFile.exists()) {
            nothingProps.load(nothingPropsFile.inputStream())
        }
        manifestPlaceholders["NOTHING_API_KEY"] =
            nothingProps.getProperty("NOTHING_API_KEY") ?: "test"
        buildConfigField(
            "String",
            "SHIPPED_ABI_QUALIFIERS",
            "\"${shippedAbiQualifiers.joinToString(",")}\""
        )

        // An app bundle ignores `splits.abi` below and packs whatever this allows, so the
        // shipped split list is the floor, not the whole list: Play measured one 32-bit
        // x86 device against the bundle and would not offer it an update once x86 was
        // dropped. Keeping x86 here costs ~6 KB, because the only x86 images are the
        // prebuilt androidx libs — the JNI bridge ships in `full` APKs only — and it keeps
        // that device updatable. `splits.abi` still declares the split list, so no x86 split
        // APK is produced and the arm artifacts are unchanged.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
        }
    }

    splits {
        abi {
            // An app bundle carries every ABI in its base module; AGP rejects ABI splits
            // alongside a bundle ("multiple shrunk-resources files"). Disable splits only for
            // exact bundle tasks; mixed APK+bundle commands fail above instead of silently
            // dropping splits.
            isEnable = requestedBundleTasks.isEmpty()
            reset()
            include(*splitAbiQualifiers.toTypedArray())
            isUniversalApk = true
        }
    }

    // Single codebase, two distribution variants:
    // full = complete GitHub app (spoof/Xposed/Magisk/Start.io/self-updater),
    // playstore = Play distribution (no spoof implementation, AdMob instead of Start.io).
    // Flavor isolation is not a promise of Play policy approval.
    flavorDimensions += "distribution"
    productFlavors {
        create("full") {
            dimension = "distribution"
            // Full-only R8/ProGuard rules (Start.io, Xposed, spoof models).
            proguardFile("src/full/proguard-rules.pro")
            // Android.mk selects the entire full-only bridge from src/full/jni.
            // Play builds no app native module (including the Unity delivery code).
            externalNativeBuild {
                ndkBuild {
                    arguments.add("CATSMOKER_FULL=1")
                }
            }
        }
        create("playstore") {
            dimension = "distribution"
        }
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(signingValue("storeFile")!!)
                storePassword = signingValue("storePassword")
                keyAlias = signingValue("keyAlias")
                keyPassword = signingValue("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release")
            else signingConfigs.getByName("debug")
            // Play Console warns "This App Bundle contains native code, and you've not uploaded
            // debug symbols" when a bundle ships .so files with no symbol table. SYMBOL_TABLE
            // embeds the .sym files of every library we build (the full-only JNI bridge) under
            // BUNDLE-METADATA, for a few KB of AAB size and no install size: the metadata is
            // stripped before delivery. FULL would add file/line info, which buys nothing here
            // because the bridge is thin and its Kotlin callers are in the mapping file.
            // The prebuilt AndroidX libraries (graphics-path, datastore-core) arrive already
            // stripped from their AARs, so no symbol file exists for them anywhere in this
            // project; Play names them on upload until AndroidX ships symbols, and that warning
            // is advisory only. See docs/BUILD.md.
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
        }
        getByName("debug") {
            isMinifyEnabled = false
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = false
        compose = true
        buildConfig = true
        aidl = true // Required for Shizuku UserService
    }

    // Prevents build failure if minor warnings occur
    lint {
        abortOnError = false
        // Surfaces future unused-resource/deprecation warnings on release builds; with
        // abortOnError=false this can never block a release. Zero runtime/APK change.
        checkReleaseBuilds = true
    }

    ndkVersion = "28.2.13676358"

    // Shared selection script only; implementation sources and JNI caller are full-only.
    externalNativeBuild {
        ndkBuild {
            path("src/main/jni/Android.mk")
        }
    }

    packaging {
        resources {
            excludes += listOf(
                "assets/$appFunctionMetadataFileName",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/license.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/notice.txt",
                "META-INF/ASL2.0"
            )
        }
    }
}

androidComponents.onVariants { variant ->
    val variantName = variant.name.replaceFirstChar { it.uppercaseChar() }
    // AppFunctions is a full-only feature (its service declaration is in src/full's manifest),
    // so only the full variant has the KSP-generated metadata to register as an asset.
    if (variant.productFlavors.single { it.first == "distribution" }.second == "full") {
        // KSP emits this as a JVM resource. Register it as an Android asset for bundle discovery.
        val appFunctionAssets = tasks.register<GenerateAppFunctionAssets>("generate${variantName}AppFunctionAssets") {
            dependsOn("ksp${variantName}Kotlin")
            metadata.set(layout.buildDirectory.file("generated/ksp/${variant.name}/resources/assets/$appFunctionMetadataFileName"))
        }
        requireNotNull(variant.sources.assets).addGeneratedSourceDirectory(
            appFunctionAssets,
            GenerateAppFunctionAssets::assetsDirectory,
        )
    }

    // Start.io (full flavor) still follows the signing key: only a release build made with the
    // production keystore serves the ID from local.properties; every other build — debug, and a
    // release build that fell back to AGP's debug key — serves the platform's test ID.
    // The Play flavor's AdMob units follow the build type instead (see the playstore branch).
    val useProductionAds = variant.buildType == "release" && releaseUsesProductionSigning
    fun adId(key: String, testId: String): String =
        if (useProductionAds) {
            val configured = adsProperties.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
            if (configured == null) {
                logger.warn(
                    "ad id $key is missing from local.properties — this production build will " +
                        "serve the test id $testId instead"
                )
            }
            configured ?: testId
        } else {
            testId
        }
    fun adField(key: String, id: String) {
        requireNotNull(variant.buildConfigFields).put(key, BuildConfigField("String", "\"$id\"", null))
    }
    when (variant.productFlavors.single { it.first == "distribution" }.second) {
        "full" -> {
            adField("STARTIO_APP_ID", adId("STARTIO_APP_ID", "205489527"))
            if (variant.buildType == "release") {
                val signingProblems = releaseSigningProblems(allowDebugReleaseSigning)
                val guard = tasks.register<FullReleaseSigningGuard>("verifyFullReleaseSigning") {
                    group = "verification"
                    description = "Fail a full release build that would ship debug-signed without explicit opt-in"
                    this.problems.set(signingProblems)
                }
                tasks.matching {
                    it.name in setOf(
                        "assembleFullRelease", "bundleFullRelease",
                        "packageFullRelease", "signFullReleaseBundle",
                    )
                }.configureEach { dependsOn(guard) }
            }
        }
        "playstore" -> {
            // Play ads follow the build type, not the signing key: debug always compiles Google's
            // sample units, release compiles the real units from secrets.properties and is
            // blocked by PlaystoreReleaseAdsGuard when they are missing or still the samples.
            val isPlayRelease = variant.buildType == "release"
            fun playAdId(key: String, testId: String): String =
                if (isPlayRelease) secretProperty(key) ?: testId else testId
            fun playField(key: String, id: String) =
                requireNotNull(variant.buildConfigFields).put(key, BuildConfigField("String", "\"$id\"", null))

            variant.manifestPlaceholders.put(
                "ADMOB_APP_ID",
                playAdId("ADMOB_APP_ID", ADMOB_TEST_APP_ID)
            )
            val bannerId = playAdId("ADMOB_BANNER_ID", ADMOB_TEST_BANNER_ID)
            playField("ADMOB_BANNER_ID", bannerId)
            // Optional per-placement Home units; an unset one inherits the Home banner unit.
            listOf(
                "ADMOB_HOME_PORTRAIT_BANNER_ID",
                "ADMOB_HOME_EXPANDED_BANNER_ID",
                "ADMOB_HOME_LANDSCAPE_BANNER_ID",
            ).forEach { key ->
                val configured = if (isPlayRelease) secretProperty(key) else null
                playField(key, configured ?: bannerId)
            }
            playField("ADMOB_GAMING_TOOLS_BANNER_ID", playAdId("ADMOB_GAMING_TOOLS_BANNER_ID", bannerId))
            playField("ADMOB_ABOUT_BANNER_ID", playAdId("ADMOB_ABOUT_BANNER_ID", bannerId))
            // Not an ad unit: the device hash AdMob prints in logcat. Empty on a release build
            // on purpose — a shipped APK must not carry a developer's device registration. A
            // diagnostic build opts in explicitly with -PadsTestDevice=<hash>, so a production
            // unit can be checked on a phone without shipping the hash.
            playField(
                "ADMOB_TEST_DEVICE_ID",
                providers.gradleProperty("adsTestDevice").orNull?.trim()?.takeIf { it.isNotEmpty() }
                    ?: if (isPlayRelease) ""
                    else secretsProperties.getProperty("ADMOB_TEST_DEVICE_ID")?.trim()
                        ?: adsProperties.getProperty("ADMOB_TEST_DEVICE_ID")?.trim().orEmpty()
            )

            if (isPlayRelease) {
                val problems = buildList {
                    if (!secretsPropertiesFile.exists()) {
                        add("secrets.properties is missing at the repository root")
                    } else {
                        adMobReleaseKeys.forEach { key ->
                            val value = secretProperty(key)
                            when {
                                value == null -> add("$key is missing from secrets.properties")
                                GOOGLE_TEST_ADS_PUBLISHER in value ->
                                    add("$key is still Google's sample unit ($value)")
                            }
                        }
                    }
                }
                val guard = tasks.register<PlaystoreReleaseAdsGuard>("verifyPlaystoreReleaseAdsSecrets") {
                    group = "verification"
                    description = "Fail a Play release build whose real AdMob units are missing"
                    this.problems.set(problems)
                }
                tasks.matching {
                    it.name in setOf(
                        "check", "assemblePlaystoreRelease", "bundlePlaystoreRelease",
                        "prePlaystoreReleaseBuild", "processPlaystoreReleaseMainManifest",
                        "generatePlaystoreReleaseBuildConfig",
                    )
                }.configureEach { dependsOn(guard) }

                // A Play Store release must never leave the build debug-signed: the upload key
                // lives only in the git-ignored signing.properties (template:
                // signing.properties.example). Play rejects a debug-signed bundle, and a
                // debug-signed artifact hitting real ad units is invalid traffic.
                val signingProblems = releaseSigningProblems(allowDebugSigning = false)
                val signingGuard = tasks.register<PlaystoreReleaseSigningGuard>(
                    "verifyPlaystoreReleaseSigning"
                ) {
                    group = "verification"
                    description = "Fail a Play release build that would ship debug-signed"
                    this.problems.set(signingProblems)
                }
                tasks.matching {
                    it.name in setOf(
                        "assemblePlaystoreRelease", "bundlePlaystoreRelease",
                        "packagePlaystoreRelease", "signPlaystoreReleaseBundle",
                    )
                }.configureEach { dependsOn(signingGuard) }
            }
        }
    }
}

dependencies {
    // --- AndroidX Core & UI ---
    implementation(libs.material) // Theme.Material3.* parents in res/values/themes.xml
    implementation(libs.activity)
    implementation(libs.core)
    implementation(libs.documentfile)
    implementation(libs.core.splashscreen)
    implementation(libs.core.ktx)

    // --- Jetpack Compose ---
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.runtime.tracing)
    implementation(libs.compose.material3)
    implementation(libs.backdrop)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coil.compose)

    // --- Hilt DI ---
    ksp(libs.kotlinMetadata)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    // @HiltWorker needs hilt-work's factory plus its own annotation processor.
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // --- Background scheduling (the recurring dexopt sweep) ---
    implementation(libs.work.runtime.ktx)

    // --- Coroutines ---
    implementation(libs.kotlinx.coroutines.android)

    // --- Google Play In-App Review (Play Store flavor only) ---
    add("playstoreImplementation", libs.play.review)
    add("playstoreImplementation", libs.play.review.ktx)
    add("playstoreImplementation", libs.kotlinx.coroutines.tasks)

    // --- AppFunctions (Android 16+ on-device AI agent tools) ---
    // Full distribution only: the service declaration lives in src/full/AndroidManifest.xml, so the
    // Play build neither compiles the library/processor nor ships the generated assets.
    add("fullImplementation", libs.appfunc)
    add("kspFull", libs.appfunccompiler)

    // --- JSON ---
    implementation(libs.gson)

    // --- Firebase Analytics (SHARED: full + playstore, same project) ---
    // AnalyticsConsent initializes it only after a saved opt-in and accepted terms.
    // The automatic Firebase provider is removed in the shared manifest.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.analytics)

    // --- Ads (variant-specific: Start.io on full, AdMob on playstore) ---
    // String-based configurations: flavor-qualified accessors (fullImplementation,
    // playstoreImplementation, ...) are not available as Kotlin-DSL members here.
    add("fullImplementation", libs.startio.sdk)
    add("fullImplementation", libs.okhttp)
    add("playstoreImplementation", libs.play.services.ads)
    add("playstoreImplementation", libs.ump)
    // Google Play Billing (remove_ads one-time product) is Play-only like AdMob.
    add("playstoreImplementation", libs.billing.ktx)

    // --- Root & System (shared: libsu + Shizuku serve the gaming engine on both) ---
    implementation(libs.libsu.core)
    // Xposed API is full-only and compileOnly (never packaged): only the Xposed
    // module in src/full references it.
    add("fullCompileOnly", libs.api) // Xposed API

    // --- Shizuku ---
    implementation(libs.shizuku.api)
    implementation(libs.provider)

    // --- Nothing Glyph Interface (GDK) ---
    // Nothing's official Glyph Developer Kit, vendored from
    // Nothing-Developer-Programme/Glyph-Developer-Kit (sdk/glyph-matrix-sdk-2.0.aar).
    // `.gitignore` ignores *.aar globally; this one path has an explicit ! exception so the
    // same bytes ship in both flavors. Nothing publishes no licence file for it — see
    // docs/GAMING_MODE.md. Every call is gated on Build.MANUFACTURER, so other phones never
    // touch the service.
    implementation(files("libs/glyph-matrix-sdk-2.0.aar"))

    // --- Testing ---
    testImplementation(libs.junit)
    testImplementation(libs.json.test)
}

ksp {
    arg("dagger.fastInit", "ENABLED")
    arg("dagger.hilt.android.internal.disableAndroidSuperclassValidation", "true")
}

abstract class GenerateAppFunctionAssets : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val metadata: RegularFileProperty

    @get:OutputDirectory
    abstract val assetsDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val source = metadata.get().asFile
        source.copyTo(assetsDirectory.file(source.name).get().asFile, overwrite = true)
    }
}

abstract class DistributionAuditTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:Input
    abstract val components: ListProperty<String>

    @get:Input
    abstract val compileComponents: ListProperty<String>

    @get:Input
    abstract val sourceDirectories: ListProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val runtimeFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val reportDirectory: DirectoryProperty

    @TaskAction
    fun export() {
        val directory = reportDirectory.get().asFile.apply { mkdirs() }
        mergedManifest.get().asFile.copyTo(directory.resolve("AndroidManifest.xml"), overwrite = true)
        directory.resolve("dependencies.txt").writeText(components.get().sorted().joinToString("\n", postfix = "\n"))
        directory.resolve("compile-dependencies.txt").writeText(compileComponents.get().sorted().joinToString("\n", postfix = "\n"))
        directory.resolve("sources.txt").writeText(sourceDirectories.get().sorted().joinToString("\n", postfix = "\n"))
        directory.resolve("artifacts.txt").writeText(
            runtimeFiles.files.map { it.absolutePath }.sorted().joinToString("\n", postfix = "\n")
        )
    }
}

abstract class FullReleaseSigningGuard : DefaultTask() {
    @get:Input
    abstract val problems: ListProperty<String>

    @TaskAction
    fun verify() {
        val issues = problems.get()
        check(issues.isEmpty()) {
            "Full release build blocked — signing is not configured:\n" +
                issues.joinToString("\n") { "  - $it" } +
                "\nConfigure signing.properties at the repository root or pass " +
                "-PallowDebugReleaseSigning=true to explicitly allow a debug-signed release."
        }
    }
}

abstract class PlaystoreReleaseSigningGuard : DefaultTask() {
    @get:Input
    abstract val problems: ListProperty<String>

    @TaskAction
    fun verify() {
        val issues = problems.get()
        check(issues.isEmpty()) {
            "Play release build blocked — the upload keystore is not configured:\n" +
                issues.joinToString("\n") { "  - $it" } +
                "\nUse Android Studio's signed-build wizard or fill signing.properties at the " +
                "repository root (see signing.properties.example). The keystore itself stays " +
                "outside the repository."
        }
    }
}

abstract class PlaystoreReleaseAdsGuard : DefaultTask() {
    @get:Input
    abstract val problems: ListProperty<String>

    @TaskAction
    fun verify() {
        val issues = problems.get()
        check(issues.isEmpty()) {
            "Play release build blocked — real AdMob ad units are required:\n" +
                issues.joinToString("\n") { "  - $it" } +
                "\nAdd the real units to the git-ignored secrets.properties at the repository " +
                "root (see secrets.properties.example)."
        }
    }
}

abstract class ReleaseManifestSecurityTest : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:Input
    abstract val distribution: Property<String>

    @TaskAction
    fun verify() {
        val android = "http://schemas.android.com/apk/res/android"
        val appId = "com.catsmoker.app"
        val full = distribution.get() == "full"
        val manifest = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder().parse(mergedManifest.get().asFile)
        val nodes = manifest.getElementsByTagName("*")
        val elements = (0 until nodes.length).map { nodes.item(it) as Element }
        val permissions = elements.filter { it.tagName.startsWith("uses-permission") }
        val allowed = setOf(
            "com.nothing.ketchum.permission.ENABLE",
            "moe.shizuku.manager.permission.API_V23",
            "com.google.android.finsky.permission.BIND_GET_INSTALL_REFERRER_SERVICE",
            "com.google.android.gms.permission.AD_ID",
            "$appId.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
        ) + setOf(
            "BLUETOOTH_CONNECT", "INTERNET", "ACCESS_NETWORK_STATE", "MODIFY_AUDIO_SETTINGS",
            "RECORD_AUDIO", "POST_NOTIFICATIONS", "ACCESS_NOTIFICATION_POLICY",
            "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "SYSTEM_ALERT_WINDOW",
            "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_SPECIAL_USE", "PACKAGE_USAGE_STATS",
            "WRITE_SECURE_SETTINGS", "RECEIVE_BOOT_COMPLETED", "WAKE_LOCK",
            "ACCESS_ADSERVICES_AD_ID", "ACCESS_ADSERVICES_ATTRIBUTION", "ACCESS_ADSERVICES_TOPICS",
        ).map { "android.permission.$it" } + if (full) {
            setOf("android.permission.REQUEST_INSTALL_PACKAGES", "android.permission.MANAGE_EXTERNAL_STORAGE",
                "android.permission.ACCESS_WIFI_STATE")
        } else {
            setOf("com.android.vending.BILLING")
        }
        val actual = permissions.map { it.getAttributeNS(android, "name") }.toSet()
        check((actual - allowed).isEmpty()) { "Unreviewed release permissions: ${actual - allowed}" }
        check("android.permission.ACCESS_NOTIFICATION_POLICY" in actual) { "Gaming Mode needs DND policy access" }
        val exported = mapOf(
            "$appId.system.MainActivity" to "",
            "$appId.screens.gaming.automation.GameAutomationActivity" to "",
            "$appId.screens.gaming.automation.GameAutomationReceiver" to "",
            // Quick Settings tile: the system tile host is the only caller, and the service
            // can only toggle the crosshair overlay the user already granted permission for.
            "$appId.screens.gaming.crosshair.CrosshairTileService" to "android.permission.BIND_QUICK_SETTINGS_TILE",
            // Home screen widget: the launcher host drives it with APPWIDGET_UPDATE. This receiver
            // only redraws and starts the engine-state collector; it performs no privileged write
            // (the two switch actions live on the non-exported GamingWidgetActionReceiver), so it
            // binds no permission.
            "$appId.screens.gaming.widget.GamingModeWidgetProvider" to "",
            "$appId.application.appfunctions.CatsmokerAppFunctionService" to "android.permission.BIND_APP_FUNCTION_SERVICE",
            "rikka.shizuku.ShizukuProvider" to "android.permission.INTERACT_ACROSS_USERS_FULL",
            "androidx.work.impl.background.systemjob.SystemJobService" to "android.permission.BIND_JOB_SERVICE",
            "androidx.work.impl.diagnostics.DiagnosticsReceiver" to "android.permission.DUMP",
            "androidx.profileinstaller.ProfileInstallReceiver" to "android.permission.DUMP",
        ) + if (full) mapOf("$appId.system.config.SpoofConfigProvider" to "") else emptyMap()
        permissions.filter {
            it.getAttributeNS(android, "name") in setOf(
                "android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE"
            )
        }.forEach {
            check(it.getAttributeNS(android, "maxSdkVersion") == "29") { "Legacy storage must remain capped at API 29" }
        }
        elements.forEach {
            val name = it.getAttributeNS(android, "name")
            val permission = it.getAttributeNS(android, "permission")
            if (it.getAttributeNS(android, "exported") == "true") {
                check(exported[name] == permission) { "Unreviewed exported component or binding permission: $name ($permission)" }
            }
            check(name.substringAfterLast('.') != "GamingNotificationListener" &&
                name != "android.service.notification.NotificationListenerService" &&
                permission != "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"
            ) { "Notification listener declaration reintroduced: $name" }
            check(name != "androidx.compose.ui.tooling.PreviewActivity") { "Compose PreviewActivity is debug-only" }
            check(full || (name.substringAfterLast('.') != "VpnFirewallService" &&
                permission != "android.permission.BIND_VPN_SERVICE")
            ) { "VPN service in the Play Store release: $name" }
        }
    }
}

// Explicit exports from AGP's selected source providers and resolved graphs. Generated
// directories are included; no inferred main+flavor directory list or fallback assumptions.
androidComponents.onVariants(
    androidComponents.selector().withBuildType("release")
) { variant ->
    val manifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
    val variantName = variant.name.replaceFirstChar { it.uppercaseChar() }
    val releaseManifestTest = tasks.register<ReleaseManifestSecurityTest>("test${variantName}ManifestSecurity") {
        group = "verification"
        description = "Check the $variantName merged manifest for unreviewed permission or component changes"
        mergedManifest.set(manifest)
        distribution.set(variant.productFlavors.single { it.first == "distribution" }.second)
    }
    tasks.matching { it.name in setOf("check", "assemble$variantName", "bundle$variantName") }.configureEach {
        dependsOn(releaseManifestTest)
    }
    val runtime = configurations.named("${variant.name}RuntimeClasspath")
    val compile = configurations.named("${variant.name}CompileClasspath")
    fun graph(configuration: NamedDomainObjectProvider<Configuration>) =
        configuration.flatMap { it.incoming.resolutionResult.rootComponent }.map { root ->
            val visited = mutableSetOf<ResolvedComponentResult>()
            fun visit(component: ResolvedComponentResult) {
                if (!visited.add(component)) return
                component.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { visit(it.selected) }
            }
            visit(root)
            visited.map { it.id.displayName }
        }
    val selectedSources = objects.listProperty(String::class.java).convention(emptyList())
    variant.sources.java?.all?.let { provider ->
        selectedSources.addAll(provider.map { dirs -> dirs.map { "java\t${it.asFile.absolutePath}" } })
    }
    variant.sources.kotlin?.all?.let { provider ->
        selectedSources.addAll(provider.map { dirs -> dirs.map { "kotlin\t${it.asFile.absolutePath}" } })
    }
    variant.sources.res?.all?.let { provider ->
        selectedSources.addAll(provider.map { groups -> groups.flatten().map { "res\t${it.asFile.absolutePath}" } })
    }
    variant.sources.assets?.all?.let { provider ->
        selectedSources.addAll(provider.map { groups -> groups.flatten().map { "assets\t${it.asFile.absolutePath}" } })
    }
    variant.sources.jniLibs?.all?.let { provider ->
        selectedSources.addAll(provider.map { groups -> groups.flatten().map { "jniLibs\t${it.asFile.absolutePath}" } })
    }
    tasks.register<DistributionAuditTask>("write${variantName}Audit") {
        group = "verification"
        description = "Export selected ${variant.name} sources, merged manifest and resolved compile/runtime graphs"
        mergedManifest.set(manifest)
        runtimeFiles.from(runtime)
        components.set(graph(runtime))
        compileComponents.set(graph(compile))
        sourceDirectories.set(selectedSources)
        reportDirectory.set(layout.buildDirectory.dir("reports/${variant.productFlavors.single { it.first == "distribution" }.second}-boundary"))
    }
}
