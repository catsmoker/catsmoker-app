package com.catsmoker.app.platform.permissions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import com.catsmoker.app.R
import com.catsmoker.app.application.distribution.VariantCapabilities
import com.catsmoker.app.application.privacy.GamingAccessConsent
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.platform.storage.StorageAccess
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Requirement model covering every capability/permission/consent requirement type in CatSmoker.
 */
sealed interface FeatureRequirement {
    data class Android(val permission: AppPermission) : FeatureRequirement
    data class Consent(val key: String) : FeatureRequirement
    data object Root : FeatureRequirement
    data object Shizuku : FeatureRequirement
    data object RootOrShizuku : FeatureRequirement
    data object RootOrShizukuOrWriteSecureSettings : FeatureRequirement
    data object RootOrShizukuOrWriteSettings : FeatureRequirement
    data object VpnConsent : FeatureRequirement
    data object InstallUnknownApps : FeatureRequirement
    data class SafUri(val uriString: String, val requireWrite: Boolean = false) : FeatureRequirement

    /**
     * Satisfied when ANY alternative is granted (e.g. the cleaner's storage grant OR root/Shizuku).
     * `full` can reach shared storage with all-files access while `playstore` and Android 11+
     * without that grant can still work through a privileged channel, so a gate that demanded
     * both would block a tool that actually works.
     */
    data class AnyOf(val alternatives: List<FeatureRequirement>) : FeatureRequirement
}

enum class RequirementFixType {
    RUNTIME_PERMISSION,
    SETTINGS_INTENT,
    CONSENT_OPT_IN,
    REQUEST_ROOT,
    REQUEST_SHIZUKU,
    OPEN_SHIZUKU_APP,
    WRITE_SECURE_SETTINGS_HINT,
    VPN_PREPARE,
    SAF_REPICK
}

data class RequirementItem(
    val requirement: FeatureRequirement,
    val status: AccessStatus,
    val titleRes: Int,
    val descriptionRes: Int,
    val fixType: RequirementFixType? = null,
    val settingsIntent: Intent? = null,
    val runtimePermissions: Array<String>? = null,
    val consentKey: String? = null,
    val safUri: String? = null,
    /** True when this item is one of several acceptable alternatives rather than a hard requirement. */
    val isAlternative: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as RequirementItem
        if (requirement != other.requirement) return false
        if (status != other.status) return false
        if (titleRes != other.titleRes) return false
        if (descriptionRes != other.descriptionRes) return false
        if (fixType != other.fixType) return false
        if (settingsIntent != other.settingsIntent) return false
        if (runtimePermissions != null) {
            if (other.runtimePermissions == null) return false
            if (!runtimePermissions.contentEquals(other.runtimePermissions)) return false
        } else if (other.runtimePermissions != null) return false
        if (consentKey != other.consentKey) return false
        if (safUri != other.safUri) return false
        if (isAlternative != other.isAlternative) return false
        return true
    }

    override fun hashCode(): Int {
        var result = requirement.hashCode()
        result = 31 * result + status.hashCode()
        result = 31 * result + titleRes
        result = 31 * result + descriptionRes
        result = 31 * result + (fixType?.hashCode() ?: 0)
        result = 31 * result + (settingsIntent?.hashCode() ?: 0)
        result = 31 * result + (runtimePermissions?.contentHashCode() ?: 0)
        result = 31 * result + (consentKey?.hashCode() ?: 0)
        result = 31 * result + (safUri?.hashCode() ?: 0)
        result = 31 * result + isAlternative.hashCode()
        return result
    }
}

data class RequirementReport(
    val requirements: List<FeatureRequirement>,
    val satisfied: List<RequirementItem>,
    val missing: List<RequirementItem>,
    val unsupported: List<RequirementItem>
) {
    val isSatisfied: Boolean get() = missing.isEmpty() && unsupported.isEmpty()
}

@Singleton
class RequirementGate @Inject constructor(
    @ApplicationContext private val context: Context,
    private val permissions: PermissionManager,
    private val shellRunner: ShellRunner
) {
    fun evaluate(requirements: List<FeatureRequirement>): RequirementReport =
        RequirementClassifier.classify(requirements, ::evaluateSingle)

    private fun evaluateSingle(req: FeatureRequirement): RequirementItem {
        return when (req) {
            is FeatureRequirement.Android -> evaluateAndroidPermission(req)
            is FeatureRequirement.Consent -> evaluateConsent(req)
            is FeatureRequirement.Root -> evaluateRoot()
            is FeatureRequirement.Shizuku -> evaluateShizuku()
            is FeatureRequirement.RootOrShizuku -> evaluateRootOrShizuku()
            is FeatureRequirement.RootOrShizukuOrWriteSecureSettings -> evaluateRootOrShizukuOrWriteSecureSettings()
            is FeatureRequirement.RootOrShizukuOrWriteSettings -> evaluateRootOrShizukuOrWriteSettings()
            is FeatureRequirement.VpnConsent -> evaluateVpnConsent()
            is FeatureRequirement.InstallUnknownApps -> evaluateInstallUnknownApps()
            is FeatureRequirement.SafUri -> evaluateSafUri(req)
            // AnyOf is expanded by RequirementClassifier before evaluation, so it never arrives here.
            is FeatureRequirement.AnyOf -> evaluateSingle(req.alternatives.first())
        }
    }

    // The two runtime permission names below are String constants, not API calls: the guard above
    // each one is what decides whether the OS even defines them.
    @android.annotation.SuppressLint("InlinedApi")
    private fun evaluateAndroidPermission(req: FeatureRequirement.Android): RequirementItem {
        val perm = req.permission
        // Always probe the live OS state: a previously published grant may have been revoked
        // while the screen or app was in the background.
        val status = permissions.checkStatus(perm)

        if (status == AccessStatus.GRANTED) {
            return RequirementItem(req, AccessStatus.GRANTED, titleForAppPermission(perm), subForAppPermission(perm))
        }

        if (status == AccessStatus.UNSUPPORTED) {
            return RequirementItem(req, AccessStatus.UNSUPPORTED, titleForAppPermission(perm), subForAppPermission(perm))
        }

        if (status == AccessStatus.VERIFYING) {
            return RequirementItem(req, AccessStatus.VERIFYING, titleForAppPermission(perm), R.string.onb_perm_verifying)
        }

        return when (perm) {
            AppPermission.NOTIFICATIONS -> {
                if (RequirementRules.notificationsRuntimePermissionRequired(Build.VERSION.SDK_INT)) {
                    RequirementItem(
                        req, status, R.string.core_perm_notif_title, R.string.core_perm_notif_sub,
                        fixType = RequirementFixType.RUNTIME_PERMISSION,
                        runtimePermissions = arrayOf(Manifest.permission.POST_NOTIFICATIONS)
                    )
                } else {
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    RequirementItem(
                        req, status, R.string.core_perm_notif_title, R.string.core_perm_notif_sub,
                        fixType = RequirementFixType.SETTINGS_INTENT,
                        settingsIntent = intent
                    )
                }
            }
            AppPermission.RECORD_AUDIO -> {
                RequirementItem(
                    req, status, R.string.core_perm_mic_title, R.string.core_perm_mic_sub,
                    fixType = RequirementFixType.RUNTIME_PERMISSION,
                    runtimePermissions = arrayOf(Manifest.permission.RECORD_AUDIO)
                )
            }
            AppPermission.BLUETOOTH -> {
                if (RequirementRules.bluetoothRuntimePermissionRequired(Build.VERSION.SDK_INT)) {
                    RequirementItem(
                        req, status, R.string.core_perm_bt_title, R.string.core_perm_bt_sub,
                        fixType = RequirementFixType.RUNTIME_PERMISSION,
                        runtimePermissions = arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
                    )
                } else {
                    RequirementItem(req, AccessStatus.UNSUPPORTED, R.string.core_perm_bt_title, R.string.core_perm_need_12)
                }
            }
            AppPermission.LEGACY_STORAGE -> {
                if (RequirementRules.legacyStorageSupported(Build.VERSION.SDK_INT)) {
                    RequirementItem(
                        req, status, R.string.core_perm_storage_title, R.string.core_perm_storage_sub,
                        fixType = RequirementFixType.RUNTIME_PERMISSION,
                        runtimePermissions = arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    )
                } else {
                    RequirementItem(req, AccessStatus.UNSUPPORTED, R.string.core_perm_storage_title, R.string.onb_perm_unsupported)
                }
            }
            AppPermission.ALL_FILES -> {
                if (RequirementRules.allFilesSupported(Build.VERSION.SDK_INT, VariantCapabilities.HAS_ALL_FILES_ACCESS)) {
                    val intent = StorageAccess.settingsIntent(context) ?: Intent(Settings.ACTION_SETTINGS)
                    RequirementItem(
                        req, status, R.string.core_perm_storage_title, R.string.core_perm_storage_sub,
                        fixType = RequirementFixType.SETTINGS_INTENT,
                        settingsIntent = intent
                    )
                } else {
                    RequirementItem(req, AccessStatus.UNSUPPORTED, R.string.core_perm_storage_title, R.string.onb_perm_unsupported)
                }
            }
            AppPermission.BATTERY_EXEMPTION -> {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                RequirementItem(
                    req, status, R.string.core_perm_battery_title, R.string.core_perm_battery_sub,
                    fixType = RequirementFixType.SETTINGS_INTENT,
                    settingsIntent = intent
                )
            }
            AppPermission.OVERLAY -> {
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())
                RequirementItem(
                    req, status, R.string.core_perm_overlay_title, R.string.core_perm_overlay_sub,
                    fixType = RequirementFixType.SETTINGS_INTENT,
                    settingsIntent = intent
                )
            }
            AppPermission.USAGE -> {
                val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                RequirementItem(
                    req, status, R.string.onb_usage_title, R.string.onb_system_summary,
                    fixType = RequirementFixType.SETTINGS_INTENT,
                    settingsIntent = intent
                )
            }
            AppPermission.DO_NOT_DISTURB -> {
                val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                RequirementItem(
                    req, status, R.string.onb_notifications_title, R.string.onb_system_summary,
                    fixType = RequirementFixType.SETTINGS_INTENT,
                    settingsIntent = intent
                )
            }
            AppPermission.WRITE_SETTINGS -> {
                val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, "package:${context.packageName}".toUri())
                RequirementItem(
                    req, status, R.string.gt_write_settings_title, R.string.gt_write_settings_sub,
                    fixType = RequirementFixType.SETTINGS_INTENT,
                    settingsIntent = intent
                )
            }
            AppPermission.WRITE_SECURE_SETTINGS -> {
                RequirementItem(
                    req, status, R.string.gt_write_secure_settings_title, R.string.gt_write_secure_settings_sub,
                    fixType = RequirementFixType.WRITE_SECURE_SETTINGS_HINT
                )
            }
            AppPermission.DEVELOPER_OPTIONS -> {
                val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                val intent = if (devIntent.resolveActivity(context.packageManager) != null) devIntent else Intent(Settings.ACTION_SETTINGS)
                RequirementItem(
                    req, status, R.string.gt_dev_options_title, R.string.gt_dev_options_sub,
                    fixType = RequirementFixType.SETTINGS_INTENT,
                    settingsIntent = intent
                )
            }
        }
    }

    private fun evaluateConsent(req: FeatureRequirement.Consent): RequirementItem {
        val granted = GamingAccessConsent.allows(context, req.key)
        val status = if (granted) AccessStatus.GRANTED else AccessStatus.DENIED
        val titleRes = when (req.key) {
            GamingAccessConsent.INVENTORY -> R.string.onb_inventory_title
            GamingAccessConsent.USAGE -> R.string.onb_usage_title
            GamingAccessConsent.NOTIFICATIONS -> R.string.onb_notifications_title
            else -> R.string.onb_tab_access
        }
        val subRes = when (req.key) {
            GamingAccessConsent.INVENTORY -> R.string.onb_inventory_visibility
            GamingAccessConsent.USAGE -> R.string.onb_system_summary
            GamingAccessConsent.NOTIFICATIONS -> R.string.onb_system_summary
            else -> R.string.onb_access_summary
        }
        return RequirementItem(
            req, status, titleRes, subRes,
            fixType = if (!granted) RequirementFixType.CONSENT_OPT_IN else null,
            consentKey = req.key
        )
    }

    private fun evaluateRoot(): RequirementItem {
        val isRooted = shellRunner.isRootAvailable()
        val status = if (isRooted) AccessStatus.GRANTED else AccessStatus.DENIED
        return RequirementItem(
            FeatureRequirement.Root, status, R.string.core_perm_root_title, R.string.core_perm_root_sub,
            fixType = if (!isRooted) RequirementFixType.REQUEST_ROOT else null
        )
    }

    private fun evaluateShizuku(): RequirementItem {
        val shizukuState = shellRunner.verifyShizukuAccessNow()
        if (shizukuState.canExecute) {
            return RequirementItem(FeatureRequirement.Shizuku, AccessStatus.GRANTED, R.string.core_perm_shizuku_title, R.string.core_perm_shizuku_sub)
        }
        val isInstalled = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api") != null
        return when {
            shizukuState.status == AccessStatus.DENIED -> RequirementItem(
                FeatureRequirement.Shizuku, AccessStatus.DENIED, R.string.core_perm_shizuku_title, R.string.core_perm_shizuku_not_granted,
                fixType = RequirementFixType.REQUEST_SHIZUKU
            )
            isInstalled -> RequirementItem(
                FeatureRequirement.Shizuku, AccessStatus.DISCONNECTED, R.string.core_perm_shizuku_title, R.string.core_perm_shizuku_not_running,
                fixType = RequirementFixType.OPEN_SHIZUKU_APP
            )
            else -> RequirementItem(
                FeatureRequirement.Shizuku, AccessStatus.UNAVAILABLE, R.string.core_perm_shizuku_title, R.string.core_perm_shizuku_not_running
            )
        }
    }

    private fun evaluateRootOrShizuku(): RequirementItem {
        val isRooted = shellRunner.isRootAvailable()
        val shizuku = shellRunner.verifyShizukuAccessNow()
        val shizukuActive = shizuku.canExecute
        if (isRooted || shizukuActive) {
            return RequirementItem(FeatureRequirement.RootOrShizuku, AccessStatus.GRANTED, R.string.gt_root_or_shizuku_title, R.string.gt_root_or_shizuku_sub)
        }
        val isShizukuInstalled = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api") != null
        val fix = when {
            shizuku.status == AccessStatus.DENIED -> RequirementFixType.REQUEST_SHIZUKU
            isShizukuInstalled -> RequirementFixType.OPEN_SHIZUKU_APP
            else -> RequirementFixType.REQUEST_ROOT
        }

        return RequirementItem(
            FeatureRequirement.RootOrShizuku, AccessStatus.DENIED, R.string.gt_root_or_shizuku_title, R.string.gt_root_or_shizuku_sub,
            fixType = fix
        )
    }

    private fun evaluateRootOrShizukuOrWriteSecureSettings(): RequirementItem {
        val isRooted = shellRunner.isRootAvailable()
        val shizukuActive = shellRunner.verifyShizukuAccessNow().canExecute
        val secureSettingsGranted = permissions.checkStatus(AppPermission.WRITE_SECURE_SETTINGS).isGranted
        if (isRooted || shizukuActive || secureSettingsGranted) {
            return RequirementItem(FeatureRequirement.RootOrShizukuOrWriteSecureSettings, AccessStatus.GRANTED, R.string.gt_write_secure_settings_title, R.string.gt_write_secure_settings_sub)
        }
        return RequirementItem(
            FeatureRequirement.RootOrShizukuOrWriteSecureSettings, AccessStatus.DENIED, R.string.gt_write_secure_settings_title, R.string.gt_write_secure_settings_sub,
            fixType = RequirementFixType.WRITE_SECURE_SETTINGS_HINT
        )
    }

    private fun evaluateRootOrShizukuOrWriteSettings(): RequirementItem {
        val isRooted = shellRunner.isRootAvailable()
        val shizukuActive = shellRunner.verifyShizukuAccessNow().canExecute
        val writeSettingsGranted = permissions.checkStatus(AppPermission.WRITE_SETTINGS).isGranted
        if (isRooted || shizukuActive || writeSettingsGranted) {
            return RequirementItem(FeatureRequirement.RootOrShizukuOrWriteSettings, AccessStatus.GRANTED, R.string.gt_write_settings_title, R.string.gt_write_settings_sub)
        }
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, "package:${context.packageName}".toUri())
        return RequirementItem(
            FeatureRequirement.RootOrShizukuOrWriteSettings, AccessStatus.DENIED, R.string.gt_write_settings_title, R.string.gt_write_settings_sub,
            fixType = RequirementFixType.SETTINGS_INTENT,
            settingsIntent = intent
        )
    }

    private fun evaluateVpnConsent(): RequirementItem {
        if (!VariantCapabilities.HAS_VPN_FIREWALL) {
            return RequirementItem(FeatureRequirement.VpnConsent, AccessStatus.UNSUPPORTED, R.string.gt_vpn_title, R.string.gt_vpn_sub)
        }
        val prepareIntent = VpnService.prepare(context)
        return if (prepareIntent == null) {
            RequirementItem(FeatureRequirement.VpnConsent, AccessStatus.GRANTED, R.string.gt_vpn_title, R.string.gt_vpn_sub)
        } else {
            RequirementItem(
                FeatureRequirement.VpnConsent, AccessStatus.DENIED, R.string.gt_vpn_title, R.string.gt_vpn_sub,
                fixType = RequirementFixType.VPN_PREPARE,
                settingsIntent = prepareIntent
            )
        }
    }

    private fun evaluateInstallUnknownApps(): RequirementItem {
        if (!VariantCapabilities.HAS_SELF_UPDATE) {
            return RequirementItem(FeatureRequirement.InstallUnknownApps, AccessStatus.UNSUPPORTED, R.string.gt_install_unknown_title, R.string.gt_install_unknown_sub)
        }
        val canInstall = context.packageManager.canRequestPackageInstalls()
        return if (canInstall) {
            RequirementItem(FeatureRequirement.InstallUnknownApps, AccessStatus.GRANTED, R.string.gt_install_unknown_title, R.string.gt_install_unknown_sub)
        } else {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
            RequirementItem(
                FeatureRequirement.InstallUnknownApps, AccessStatus.DENIED, R.string.gt_install_unknown_title, R.string.gt_install_unknown_sub,
                fixType = RequirementFixType.SETTINGS_INTENT,
                settingsIntent = intent
            )
        }
    }

    private fun evaluateSafUri(req: FeatureRequirement.SafUri): RequirementItem {
        val hasAccess = context.contentResolver.persistedUriPermissions.any {
            it.uri.toString() == req.uriString && it.isReadPermission && (!req.requireWrite || it.isWritePermission)
        }
        return if (hasAccess) {
            RequirementItem(req, AccessStatus.GRANTED, R.string.gt_saf_title, R.string.gt_saf_sub)
        } else {
            RequirementItem(
                req, AccessStatus.DENIED, R.string.gt_saf_title, R.string.gt_saf_sub,
                fixType = RequirementFixType.SAF_REPICK,
                safUri = req.uriString
            )
        }
    }

    private fun titleForAppPermission(perm: AppPermission): Int = when (perm) {
        AppPermission.NOTIFICATIONS -> R.string.core_perm_notif_title
        AppPermission.RECORD_AUDIO -> R.string.core_perm_mic_title
        AppPermission.BLUETOOTH -> R.string.core_perm_bt_title
        AppPermission.LEGACY_STORAGE, AppPermission.ALL_FILES -> R.string.core_perm_storage_title
        AppPermission.BATTERY_EXEMPTION -> R.string.core_perm_battery_title
        AppPermission.OVERLAY -> R.string.core_perm_overlay_title
        AppPermission.USAGE -> R.string.onb_usage_title
        AppPermission.DO_NOT_DISTURB -> R.string.onb_notifications_title
        AppPermission.WRITE_SETTINGS -> R.string.gt_write_settings_title
        AppPermission.WRITE_SECURE_SETTINGS -> R.string.gt_write_secure_settings_title
        AppPermission.DEVELOPER_OPTIONS -> R.string.gt_dev_options_title
    }

    private fun subForAppPermission(perm: AppPermission): Int = when (perm) {
        AppPermission.NOTIFICATIONS -> R.string.core_perm_notif_sub
        AppPermission.RECORD_AUDIO -> R.string.core_perm_mic_sub
        AppPermission.BLUETOOTH -> R.string.core_perm_bt_sub
        AppPermission.LEGACY_STORAGE, AppPermission.ALL_FILES -> R.string.core_perm_storage_sub
        AppPermission.BATTERY_EXEMPTION -> R.string.core_perm_battery_sub
        AppPermission.OVERLAY -> R.string.core_perm_overlay_sub
        AppPermission.USAGE -> R.string.onb_system_summary
        AppPermission.DO_NOT_DISTURB -> R.string.onb_system_summary
        AppPermission.WRITE_SETTINGS -> R.string.gt_write_settings_sub
        AppPermission.WRITE_SECURE_SETTINGS -> R.string.gt_write_secure_settings_sub
        AppPermission.DEVELOPER_OPTIONS -> R.string.gt_dev_options_sub
    }
}
