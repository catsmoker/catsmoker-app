package com.catsmoker.app.screens.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.catsmoker.app.BuildConfig
import com.catsmoker.app.platform.io.drainBoundedBytes
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Full-variant GitHub-release self-updater.
 *
 * Called only by [FullSettingsViewModel]. Play has neither this implementation
 * nor an updater stub, parser or orchestration state. Store updates stay with Play.
 *
 * Release contract (verified against the live API 2026-10-09): tags are
 * `{versionCode}-{versionName}` (`11-2.0.5`), so the authoritative comparison
 * is numeric on the code, never lexicographic on the name; APK assets carry a
 * `digest: "sha256:..."` plus size. Drafts never appear in the listing;
 * prereleases are skipped unless explicitly wanted (an all-prerelease listing
 * means no update, not the first entry). Nothing is ever downgraded. Releases
 * publish per-ABI splits next to the universal APK; the updater always takes
 * the universal one.
 *
 * Network work runs on Dispatchers.IO internally — safe to call from any dispatcher.
 * Progress callbacks inherit the IO context; StateFlow.update is thread-safe, but
 * Compose state writes must hop to Main in the caller.
 */
/**
 * Whether [name] carries an ABI qualifier as a whole filename token. The qualifier list comes
 * from the same BuildConfig value the Gradle build uses for `ndk.abiFilters`, so AGP splits
 * and the updater cannot drift apart. Hyphenated ABIs such as `arm64-v8a` are matched with a
 * hyphen (or filename end) on both sides, never by a blind substring test.
 */
internal fun isAbiQualifiedApkName(
    name: String,
    qualifiers: List<String> = BuildConfig.SHIPPED_ABI_QUALIFIERS.split(',').filter { it.isNotBlank() }
): Boolean {
    val stem = name.substringBeforeLast('.', name).lowercase(Locale.US)
    return qualifiers.any { qualifier ->
        val needle = qualifier.lowercase(Locale.US)
        var index = stem.indexOf(needle)
        var matched = false
        while (index >= 0) {
            val beforeOk = index == 0 || stem[index - 1] == '-'
            val end = index + needle.length
            val afterOk = end == stem.length || stem[end] == '-'
            if (beforeOk && afterOk) {
                matched = true
                break
            }
            index = stem.indexOf(needle, index + 1)
        }
        matched
    }
}

object SelfUpdater {
    const val SUPPORTED = true

    const val API_URL = "https://api.github.com/repos/catsmoker/catsmoker-app/releases"

    /** Parsed `{versionCode}-{versionName}` tag; code is null for legacy unprefixed tags. */
    data class TagVersion(val code: Int?, val name: String)

    data class UpdateInfo(
        val tagName: String,
        val downloadUrl: String?,
        val sha256Hex: String? = null,
        val sizeBytes: Long? = null,
        /** Release body, truncated for dialog display. Null when the release has none. */
        val notes: String? = null
    )

    sealed interface CheckResult {
        data object NoReleases : CheckResult
        data object UpToDate : CheckResult
        data class Available(val info: UpdateInfo) : CheckResult
        data class Failed(val message: String) : CheckResult
    }

    /**
     * Splits a `11-2.0.5` tag into its numeric code and version name. A tag
     * without a numeric `code-` prefix keeps the whole tag as the name with a
     * null code, so legacy tags compare by semver name instead of failing.
     */
    fun parseTagVersion(tag: String): TagVersion {
        val dash = tag.indexOf('-')
        if (dash > 0) {
            val code = tag.substring(0, dash).toIntOrNull()
            if (code != null && dash + 1 < tag.length) {
                return TagVersion(code, tag.substring(dash + 1))
            }
        }
        return TagVersion(null, tag)
    }

    /**
     * Picks the newest releasable update from a releases listing, or null when
     * nothing newer exists. Pure: no network, no clock, fully unit-tested
     * against the real API shape.
     */
    fun selectUpdate(
        releases: JSONArray,
        currentCode: Int?,
        currentName: String,
        wantPreRelease: Boolean
    ): UpdateInfo? {
        for (i in 0 until releases.length()) {
            val release = releases.optJSONObject(i) ?: continue
            if (release.optBoolean("draft", false)) continue
            if (release.optBoolean("prerelease", false) && !wantPreRelease) continue
            val tag = release.optString("tag_name").takeIf { it.isNotBlank() } ?: continue
            if (!isNewer(parseTagVersion(tag), currentCode, currentName)) continue
            return UpdateInfo(
                tagName = tag,
                downloadUrl = pickApkUrl(release),
                sha256Hex = pickApkDigest(release),
                sizeBytes = pickApkSize(release),
                notes = release.optString("body").takeIf { it.isNotBlank() }?.take(NOTES_MAX_CHARS)
            )
        }
        return null
    }

    /**
     * Whether the installed app already satisfies a pending update tag:
     * version code at or past the tag's code, or equal names when the tag
     * carries no code. Used once after the installer returns.
     */
    fun isTagInstalled(tagName: String, currentCode: Int, currentName: String): Boolean {
        val tag = parseTagVersion(tagName)
        if (tag.code != null) return currentCode >= tag.code
        return tag.name == currentName
    }

    private fun isNewer(tag: TagVersion, currentCode: Int?, currentName: String): Boolean {
        if (tag.code != null && currentCode != null) return tag.code > currentCode
        return isNameNewer(tag.name, currentName)
    }

    private fun pickApkUrl(release: JSONObject): String? =
        pickApkAsset(release)?.optString("browser_download_url")?.takeIf { it.isNotBlank() }

    private fun pickApkDigest(release: JSONObject): String? {
        // API shape is "sha256:<hex>"; anything else is not a checksum we verify.
        return pickApkAsset(release)?.optString("digest")?.removePrefix("sha256:")?.takeIf {
            it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' }
        }
    }

    private fun pickApkSize(release: JSONObject): Long? =
        pickApkAsset(release)?.optLong("size", -1L)?.takeIf { it > 0 }

    /**
     * The one APK asset the download, its expected checksum and its size all come
     * from — they must describe the same file or the read-back check would reject
     * an honest download.
     *
     * Release pages publish per-ABI splits (`app-full-arm64-v8a-release.apk`)
     * beside the universal `app-full-release.apk`, and asset order is upload order,
     * so "the first .apk" hands a 32-bit or x86 device an APK it cannot install.
     * Prefer the asset with no ABI qualifier; fall back to the first APK only for
     * listings that carry splits alone.
     */
    private fun pickApkAsset(release: JSONObject): JSONObject? {
        val assets = release.optJSONArray("assets") ?: return null
        var firstApk: JSONObject? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            if (!name.endsWith(".apk")) continue
            if (firstApk == null) firstApk = asset
            if (!isAbiQualifiedApkName(name)) return asset
        }
        return firstApk
    }

    suspend fun checkForUpdate(isPreRelease: Boolean, versionCode: Int, versionName: String): CheckResult {
        return try {
            val releases = fetchReleases()
            if (releases.length() == 0) return CheckResult.NoReleases
            val info = selectUpdate(releases, versionCode, versionName, isPreRelease)
            if (info != null) CheckResult.Available(info) else CheckResult.UpToDate
        } catch (e: Exception) {
            CheckResult.Failed(e.message ?: "?")
        }
    }

    /**
     * Downloads the APK to a private cache file, reporting 0..1 progress.
     * Returns the file, or null when no URL was available. Throws on I/O
     * failure, insufficient storage, or cancellation (callers surface those).
     */
    suspend fun downloadUpdate(
        cacheDir: File,
        url: String?,
        expectedSize: Long?,
        onProgress: (Float) -> Unit
    ): File? {
        if (url == null) return null
        val call = apkDownloadClient.newCall(Request.Builder().url(url).build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            CoroutineScope(continuation.context).launch(Dispatchers.IO) {
                val directory = File(cacheDir, UPDATE_CACHE_DIR)
                var destination: File? = null
                try {
                    if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
                        throw java.io.IOException("update cache unavailable")
                    }
                    val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(2)
                    directory.listFiles().orEmpty().filter {
                        it.isFile && it.name.startsWith("update-") && it.lastModified() < cutoff
                    }.forEach { it.delete() }
                    val downloaded = call.execute().use { response ->
                        if (response.code != HttpURLConnection.HTTP_OK) throw java.io.IOException("HTTP ${response.code}")
                        val body = response.body
                        val contentLength = body.contentLength().takeIf { it >= 0 }
                        if (expectedSize != null && contentLength != null && contentLength != expectedSize) {
                            throw java.io.IOException("APK size does not match the release")
                        }
                        val fileLength = expectedSize ?: contentLength
                        if (fileLength != null && fileLength > directory.usableSpace - DOWNLOAD_HEADROOM_BYTES) {
                            throw java.io.IOException("insufficient storage")
                        }
                        val file = File.createTempFile("update-", ".apk", directory)
                        destination = file
                        val input = body.byteStream()
                        val bytesWritten = FileOutputStream(file).use { output ->
                            val data = ByteArray(8192)
                            var total = 0L
                            var count: Int
                            while (input.read(data).also { count = it } != -1) {
                                ensureActive()
                                total += count
                                if (fileLength != null && total > fileLength) {
                                    throw java.io.IOException("APK size does not match the release")
                                }
                                output.write(data, 0, count)
                                if (fileLength != null && fileLength > 0) {
                                    onProgress(total.toFloat() / fileLength)
                                }
                            }
                            total
                        }
                        ensureActive()
                        if (bytesWritten == 0L || (fileLength != null && bytesWritten != fileLength)) {
                            throw java.io.IOException("incomplete APK download")
                        }
                        file
                    }
                    continuation.resume(downloaded) { _, file, _ -> file.delete() }
                    destination = null
                } catch (e: Exception) {
                    destination?.delete()
                    destination = null
                    continuation.resumeWithException(e)
                } finally {
                    destination?.delete()
                }
            }
        }
    }

    private val apkDownloadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    internal const val UPDATE_CACHE_DIR = "update_apk"

    /** SHA-256 hex of a file, or null when it cannot be read. */
    fun sha256HexOf(file: File): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val data = ByteArray(8192)
            var count: Int
            while (input.read(data).also { count = it } != -1) {
                digest.update(data, 0, count)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        null
    }

    /**
     * Whether [file] is safe to hand to the package installer: same package
     * id as this app plus a signing certificate identical to the installed
     * one. Anything unreadable or mismatched refuses — never installs blind.
     */
    fun isCompatibleApk(context: Context, file: File): Boolean {
        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                legacySignaturesFlag()
            }
            val archive = pm.getPackageArchiveInfo(file.absolutePath, flags)
                ?: return false
            if (archive.packageName != context.packageName) return false

            val installedPackage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(context.packageName, legacySignaturesFlag())
            }

            val archiveSigs = extractSignatures(archive)
            val installedSigs = extractSignatures(installedPackage)

            archiveSigs.isNotEmpty() && archiveSigs == installedSigs
        } catch (_: Exception) {
            false
        }
    }

    private fun extractSignatures(packageInfo: PackageInfo): Set<Signature> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = packageInfo.signingInfo ?: return emptySet()
            val signatures = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
            return signatures?.toSet() ?: emptySet()
        } else {
            return legacySignatures(packageInfo)
        }
    }

    /**
     * `GET_SIGNATURES` is deprecated on API 28+ but remains the only certificate flag on API 27,
     * which this app still supports. The constant is public and unchanged there; reflection keeps
     * the call off the compile-time deprecation list instead of suppressing it.
     */
    private fun legacySignaturesFlag(): Int =
        runCatching {
            PackageManager::class.java.getField("GET_SIGNATURES").getInt(null)
        }.getOrDefault(0)

    /** The pre-API-28 counterpart of [PackageInfo.signingInfo] on the package info record. */
    private fun legacySignatures(packageInfo: PackageInfo): Set<Signature> =
        runCatching {
            val field = PackageInfo::class.java.getField("signatures")
            (field.get(packageInfo) as? Array<*>)?.filterIsInstance<Signature>()?.toSet().orEmpty()
        }.getOrDefault(emptySet())

    enum class InstallOutcome {
        /** The package installer was launched; the user still has to confirm. */
        HANDED_TO_INSTALLER,
        /** "Install unknown apps" is not granted yet; Settings was opened and the file is kept. */
        NEEDS_INSTALL_PERMISSION,
        /** Nothing could be launched. */
        FAILED
    }

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /**
     * Whether the verified APK must be kept on disk after [outcome].
     *
     * Only a hard failure earns a delete. `NEEDS_INSTALL_PERMISSION` means the user is on their
     * way to Android's "install unknown apps" screen with a package that already passed the
     * signature and size checks — deleting it there forced a full re-download after the grant.
     */
    fun keepStagedApk(outcome: InstallOutcome): Boolean = outcome != InstallOutcome.FAILED

    fun installUpdate(context: Context, file: File): InstallOutcome {
        if (!canInstallPackages(context)) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                "package:${context.packageName}".toUri()
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(settingsIntent)
                InstallOutcome.NEEDS_INSTALL_PERMISSION
            } catch (_: Exception) {
                InstallOutcome.FAILED
            }
        }
        val uri = try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (_: Exception) {
            return InstallOutcome.FAILED
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        // The intent flag alone did not produce a live grant: the installer was denied at
        // provider acquisition ("not exported from UID") and failed staging with a parse
        // error on API 34, so the update never reached the confirmation dialog. An explicit
        // grant is recorded independently of how the intent is delivered and survives the
        // installer handing the URI to its own staging activity. Visibility for that lookup
        // comes from the APK-install <queries> intent in the manifest.
        try {
            context.packageManager
                .queryInstalledInstallerPackages(intent)
                .forEach { packageName ->
                    context.grantUriPermission(
                        packageName,
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
        } catch (_: Exception) {
            // The intent flag still carries the read grant; the package lookup is best-effort.
        }
        return try {
            context.startActivity(intent)
            InstallOutcome.HANDED_TO_INSTALLER
        } catch (_: Exception) {
            InstallOutcome.FAILED
        }
    }

    /**
     * Package names of installed activities that can accept an APK VIEW intent.
     *
     * Visibility hides other packages on API 30+; the APK-install `<queries>` intent in the
     * manifest is what makes the system installer resolvable here. An empty list only means
     * nothing resolved, so the caller still attempts the delivery that carries the intent flag.
     */
    private fun PackageManager.queryInstalledInstallerPackages(apkIntent: Intent): List<String> {
        val matches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            queryIntentActivities(
                apkIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
            )
        } else {
            queryIntentActivities(apkIntent, PackageManager.MATCH_ALL)
        }
        return matches.map { it.activityInfo.packageName }
    }

    private suspend fun fetchReleases(): JSONArray = withContext(Dispatchers.IO) {
        val url = URL(API_URL)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
        }
        try {
            conn.setRequestProperty("User-Agent", "Catsmoker-App")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            val code = conn.responseCode
            if (code == 403 || code == 429) {
                throw java.io.IOException("rate limited (HTTP $code)")
            }
            if (code !in 200..299) throw java.io.IOException("HTTP $code")
            val bytes = conn.inputStream.use { it.drainBoundedBytes(MAX_RELEASES_RESPONSE_BYTES + 1) }
            if (bytes.size > MAX_RELEASES_RESPONSE_BYTES) {
                throw java.io.IOException("release response too large")
            }
            JSONArray(String(bytes, Charsets.UTF_8))
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Semver-name fallback for legacy tags without a numeric code prefix:
     * strictly newer names only, so equal versions (and anything unparseable)
     * never offer a downgrade-shaped "update".
     */
    private fun isNameNewer(githubVersion: String, currentVersion: String): Boolean {
        try {
            val v1 = githubVersion.trimStart('v').split(".").map { it.toInt() }
            val v2 = currentVersion.trimStart('v').split(".").map { it.toInt() }
            for (i in 0 until max(v1.size, v2.size)) {
                val n1 = v1.getOrElse(i) { 0 }
                val n2 = v2.getOrElse(i) { 0 }
                if (n1 > n2) return true
                if (n1 < n2) return false
            }
        } catch (_: Exception) {}
        return false
    }

    /** Headroom above the APK size demanded before downloading. */
    private const val DOWNLOAD_HEADROOM_BYTES = 20L * 1024 * 1024

    /** Release notes kept for the dialog; bodies run to kilobytes. */
    private const val NOTES_MAX_CHARS = 2000

    /** Upper bound for the GitHub releases JSON response, drained to EOF before rejecting. */
    private const val MAX_RELEASES_RESPONSE_BYTES = 2 * 1024 * 1024
}
