package com.catsmoker.app.system.config

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.Settings
import androidx.core.net.toUri
import com.catsmoker.app.screens.spoofing.data.repository.SpoofRepository
import com.catsmoker.app.screens.spoofing.hooks.MemoryHooks
import com.catsmoker.app.screens.spoofing.hooks.UniversalHookGate
import com.catsmoker.app.screens.spoofing.hooks.XposedConfig
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.runBlocking

class SpoofConfigProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.catsmoker.app.configprovider"
        const val FILE_NAME = "resolved_profile.conf"
        val CONFIG_URI: Uri = "content://$AUTHORITY/$FILE_NAME".toUri()
        const val COLUMN_CONTENT = "content"
        const val METHOD_GET_CONFIG = "get_config"
        const val METHOD_GET_MODULE_APK = "get_module_apk"
        const val COLUMN_APK = "apk"
        const val QUERY_PACKAGE = "package"

        /**
         * Returns true when this provider is visible to [context]'s package under API 30+
         * package-visibility filtering.
         *
         * Calling `contentResolver.call(CONFIG_URI, ...)` directly from an app that lacks
         * `<queries>` for CatSmoker makes `ActivityThread.acquireProvider` log
         * `E ActivityThread: Failed to find provider info for com.catsmoker.app.configprovider`
         * before throwing `IllegalArgumentException`. Checking `resolveContentProvider` first
         * fails silently so callers fall straight through to the `Settings.Global` fallback (and
         * keeps CatSmoker out of `forceQueryable`).
         */
        @Suppress("DEPRECATION")
        fun isVisibleTo(context: Context): Boolean = try {
            val pm = context.packageManager ?: return false
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveContentProvider(AUTHORITY, PackageManager.ComponentInfoFlags.of(0))
            } else {
                pm.resolveContentProvider(AUTHORITY, 0)
            }
            info != null
        } catch (_: Throwable) {
            false
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface SpoofConfigEntryPoint {
        fun repository(): SpoofRepository
    }

    private fun getRepository(): SpoofRepository {
        val appContext = context?.applicationContext ?: throw IllegalStateException("Context missing")
        val entryPoint = EntryPointAccessors.fromApplication(appContext, SpoofConfigEntryPoint::class.java)
        return entryPoint.repository()
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val requestedPackage = resolvePackageName(uri, selectionArgs?.getOrNull(0))
        val content = resolveConfig(requestedPackage) ?: return null
        
        return MatrixCursor(arrayOf(COLUMN_CONTENT)).apply {
            addRow(arrayOf(content))
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == METHOD_GET_MODULE_APK) {
            // The Xposed module extracts its native bridge from this APK while running in a
            // target process. Xposed may load module code from memory, so the
            // module cannot always derive the path from its classloader; this is the
            // authoritative answer. Expose it to our own UID, UIDs with an assigned profile,
            // and packages the user's enabled universal hooks may target, never arbitrary
            // installed callers.
            if (!isModuleApkAuthorized()) return null
            val sourceDir = context?.applicationInfo?.sourceDir ?: return null
            return Bundle().apply { putString(COLUMN_APK, sourceDir) }
        }
        if (method != METHOD_GET_CONFIG) return super.call(method, arg, extras)
        
        val requestedPackage = resolvePackageName(CONFIG_URI, arg)
        val content = resolveConfig(requestedPackage) ?: return null
        
        return Bundle().apply {
            putString(COLUMN_CONTENT, content)
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (FILE_NAME != uri.lastPathSegment || "r" != mode) {
            throw FileNotFoundException("Unknown config uri: $uri")
        }
        
        val requestedPackage = resolvePackageName(uri, null)
        val content = resolveConfig(requestedPackage) ?: throw FileNotFoundException("No profile assigned")
        
        return try {
            val pipe = ParcelFileDescriptor.createPipe()
            val writer = Thread({
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use {
                        it.write(content.toByteArray(Charsets.UTF_8))
                    }
                } catch (ignored: IOException) {}
            }, "catsmoker-config-provider")
            writer.start()
            pipe[0]
        } catch (e: IOException) {
            throw FileNotFoundException(e.message)
        }
    }

    override fun getType(uri: Uri): String = "text/plain"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private fun resolveConfig(packageName: String?): String? {
        if (packageName.isNullOrBlank()) return null
        return runBlocking {
            val repo = getRepository()
            val profile = repo.getProfileForPackage(packageName) ?: return@runBlocking null
            val data = repo.loadData()
            repo.renderConfig(profile, data.globalProperties)
        }
    }

    /**
     * Decides whose profile the current caller is allowed to see.
     *
     * The provider has to stay exported because the Xposed hooks read it from inside the target
     * app's process, under that app's UID. So a caller only ever gets its own profile — otherwise
     * any installed app could name packages one by one and enumerate the user's whole spoof setup.
     *
     * @return the package whose profile to render, or null when the caller asked for someone else's.
     */
    private fun isModuleApkAuthorized(): Boolean {
        val callingUid = Binder.getCallingUid()
        if (callingUid == Process.myUid()) return true
        val pm = context?.packageManager
        val packages = runCatching { pm?.getPackagesForUid(callingUid) }
            .getOrNull().orEmpty().filter { it.isNotBlank() }.toSet()
        val resolver = context?.contentResolver
        val universalHooksOn = runCatching {
            if (resolver == null) return@runCatching false
            MemoryHooks.isUnityFpsEnabled(resolver) || MemoryHooks.isUnrealHookEnabled(resolver)
        }.getOrDefault(false)
        val safeModePackages = runCatching {
            val data = runBlocking { getRepository().loadData() }
            UniversalHookGate.parseSafeModePackages(data.globalProperties[XposedConfig.KEY_SAFE_MODE_PACKAGES])
        }.getOrElse {
            runCatching {
                val fromGlobal = resolver?.let {
                    Settings.Global.getString(it, XposedConfig.KEY_GLOBAL_SAFE_MODE_PACKAGES)
                }
                UniversalHookGate.parseSafeModePackages(fromGlobal)
            }.getOrDefault(emptySet())
        }
        return isModuleApkCallerAuthorized(
            callingUid = callingUid,
            ourUid = Process.myUid(),
            callerPackages = packages,
            universalHookEnabled = universalHooksOn,
            safeModePackages = safeModePackages,
            isTargetable = { pkg ->
                val systemFlagged = runCatching {
                    ((pm?.getApplicationInfo(pkg, 0)?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0
                }.getOrNull()
                UniversalHookGate.isTargetable(pkg, systemFlagged, safeModePackages = safeModePackages)
            }
        ) { pkg ->
            runBlocking { getRepository().getProfileForPackage(pkg) != null }
        }
    }

    private fun resolvePackageName(uri: Uri, requestedPackage: String?): String? {
        val explicit = requestedPackage?.trim()?.takeIf { it.isNotEmpty() }
            ?: uri.getQueryParameter(QUERY_PACKAGE)?.trim()?.takeIf { it.isNotEmpty() }
        return resolvePackageNameForTest(
            callingUid = Binder.getCallingUid(),
            callingPackage = callingPackage,
            explicitPackage = explicit,
            ourUid = Process.myUid(),
            ourPackageName = context?.packageName ?: "",
            packageManager = context?.packageManager
        )
    }
}

/** Top-level wrapper so the pure decision logic can be unit-tested without a ContentProvider instance. */
internal fun resolvePackageNameForTest(
    callingUid: Int,
    callingPackage: String?,
    explicitPackage: String?,
    ourUid: Int,
    ourPackageName: String,
    packageManager: PackageManager?
): String? {
    // Our own UI resolves arbitrary packages to preview what a profile renders to.
    if (callingUid == ourUid) return explicitPackage ?: ourPackageName

    // The UID is the only identity Binder gives us; package names supplied by the caller are
    // hints, never authority. Derive the real package set from the UID and answer only from it.
    val uidPackages = runCatching { packageManager?.getPackagesForUid(callingUid) }
        .getOrNull()
        .orEmpty()
        .filter { it.isNotBlank() }
        .toSet()
    return resolvePackageNameForUid(uidPackages, callingPackage, explicitPackage)
}

/** Own UID is always allowed; a foreign UID needs an eligible (non-Safe-Mode) assigned or hookable package. */
internal fun isModuleApkCallerAuthorized(
    callingUid: Int,
    ourUid: Int,
    callerPackages: Set<String>,
    universalHookEnabled: Boolean = false,
    safeModePackages: Set<String> = emptySet(),
    isTargetable: (String) -> Boolean = { false },
    hasAssignedProfile: (String) -> Boolean
): Boolean {
    if (callingUid == ourUid) return true
    val eligiblePackages = callerPackages.filterNot { it in safeModePackages }
    if (eligiblePackages.isEmpty()) return false
    if (eligiblePackages.any(hasAssignedProfile)) return true
    return universalHookEnabled && eligiblePackages.any(isTargetable)
}

/** Pure UID-package-set decision shared by the provider and its JVM tests. */
internal fun resolvePackageNameForUid(
    uidPackages: Set<String>,
    callingPackage: String?,
    explicitPackage: String?
): String? {
    if (uidPackages.isEmpty()) return null
    if (explicitPackage != null) return explicitPackage.takeIf { it in uidPackages }
    return callingPackage?.takeIf { it.isNotEmpty() && it in uidPackages }
}
