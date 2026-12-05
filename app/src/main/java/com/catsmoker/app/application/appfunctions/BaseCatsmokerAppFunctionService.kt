package com.catsmoker.app.application.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionPermissionRequiredException
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.catsmoker.app.platform.shell.ShellRunner
import com.catsmoker.app.screens.gaming.GameSettingsStore
import com.catsmoker.app.screens.gaming.cleaning.CleanerPatternStore
import com.catsmoker.app.screens.gaming.cleaning.CleaningFeature
import com.catsmoker.app.screens.gaming.mode.GamingEngine
import com.catsmoker.app.screens.gaming.mode.GamingModeJobRunner
import com.catsmoker.app.screens.gaming.mode.GamingModeState
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * @param deletedItems Number of scanned items removed.
 * @param failedItems Number of scanned items whose deletion could not be verified.
 * @param scanLimitations Parts of the scan that could not be completed.
 * @param trimmedInternalCaches True if Android accepted the cache trim, false if it failed,
 * or null if no privileged channel was available to try it.
 */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AppFunctionCleanResult(
    val deletedItems: Int,
    val failedItems: Int,
    val scanLimitations: List<String>,
    val trimmedInternalCaches: Boolean?,
)

/**
 * AppFunction service entry point exposing core CatSmoker performance and gaming workflows
 * to system AI agents and shortcuts on Android 16+.
 */
@RequiresApi(36)
@AndroidEntryPoint
@AppFunctionServiceEntryPoint(
    serviceName = "CatsmokerAppFunctionService",
    appFunctionXmlFileName = "catsmoker_app_function_service",
)
abstract class BaseCatsmokerAppFunctionService : AppFunctionService() {

    @Inject internal lateinit var gamingJobs: GamingModeJobRunner
    @Inject internal lateinit var gamingEngine: GamingEngine
    @Inject internal lateinit var gameSettings: GameSettingsStore
    @Inject internal lateinit var shellRunner: ShellRunner
    @Inject internal lateinit var cleanerPatternStore: CleanerPatternStore

    /**
     * Activates Gaming Mode using the user's currently selected game or global profile.
     *
     * @return True if Gaming Mode reached the active state, or false if activation could not complete.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun activateGamingMode(): Boolean = withContext(Dispatchers.IO) {
        requireTermsAccepted()
        if (!shellRunner.hasPrivilege()) {
            throw AppFunctionPermissionRequiredException(
                "Root or Shizuku privilege is required to activate Gaming Mode."
            )
        }
        if (gamingEngine.state.value is GamingModeState.Active) {
            return@withContext true
        }
        if (gamingEngine.sessionOpen.value || gamingEngine.recovery.value.isNeeded) {
            throw AppFunctionInvalidArgumentException(
                "An active or unrecovered Gaming Mode session already exists; restore it in CatSmoker first."
            )
        }
        val selectedPackage = gameSettings.selection.value.packageName
        gamingJobs.activate(selectedPackage).join()
        gamingEngine.state.value is GamingModeState.Active
    }

    /**
     * Scans storage and removes non-aggressive junk files and app caches.
     *
     * @param aggressive Must be false. Aggressive cleanup requires confirmation in CatSmoker.
     * @return File deletion counts, scan limitations, and the Android cache-trim outcome.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun cleanDeviceMemory(aggressive: Boolean = false): AppFunctionCleanResult = withContext(Dispatchers.IO) {
        requireTermsAccepted()
        if (aggressive) {
            throw AppFunctionInvalidArgumentException(
                "Open Gaming Tools > Storage Cleaner in CatSmoker to review and confirm aggressive cleanup."
            )
        }
        val report = CleaningFeature.scan(
            context = this@BaseCatsmokerAppFunctionService,
            shellRunner = shellRunner,
            userKeepEntries = cleanerPatternStore.getKeepEntries(),
            userCleanPatterns = cleanerPatternStore.getCleanPatterns(),
        )
        if (!report.scannedAnything) {
            throw AppFunctionPermissionRequiredException(
                "No storage could be scanned. Check storage access in CatSmoker before retrying."
            )
        }
        val targets = report.results.filterNot { it.category.isAggressive }
        val result = CleaningFeature.clean(shellRunner, targets)
        AppFunctionCleanResult(
            deletedItems = result.deletedItems,
            failedItems = result.failedItems,
            scanLimitations = report.limitations,
            trimmedInternalCaches = result.trimmedInternalCaches.takeIf { result.privileged },
        )
    }

    private fun requireTermsAccepted() {
        val accepted = getSharedPreferences("app_prefs", MODE_PRIVATE)
            .getBoolean("terms_accepted", false)
        if (!accepted) {
            throw AppFunctionPermissionRequiredException(
                "Accept CatSmoker terms and privacy choices in the app before invoking AppFunctions."
            )
        }
    }
}
