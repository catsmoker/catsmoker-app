package com.catsmoker.app.features.spoofdevice.root

import android.util.Log
import com.catsmoker.app.screens.spoofing.hooks.XposedConfig
import com.catsmoker.app.screens.spoofing.hooks.PropAliases
import com.catsmoker.app.system.shell.NativeBridge
import de.robv.android.xposed.XposedBridge
import java.util.concurrent.TimeUnit
import com.catsmoker.app.format.ignoreFailure

/**
 * The native half of the spoof channel: properties read through NDK/bionic
 * (`__system_property_get`, `__system_property_read_callback`, `__system_property_read`) and
 * the GL strings read through the native `glGetString`.
 *
 * Why it exists: the Java hooks cover Java readers and [GetPropInterceptor] covers spawned
 * `getprop` binaries, but neither reaches a reader inside the target's own native code — a game
 * SDK, an anti-cheat library, Unity's native renderer. Those read the *device* while the same
 * process's Java readers see the profile, and that disagreement is a stronger signal than
 * either value alone (the same both-channels test [GetPropInterceptor] exists for).
 *
 * How it reaches the process: through the library every other surface already ships
 * (`libcatsmoker_bridge.so`). The host framework's native module API — declared in the module's
 * full-only `assets/native_init` — calls the library's `native_init` entry point when it loads
 * and hands it that framework's inline-hook engine. The hooks, the fixed-size tables and the
 * state mask live in `app/src/main/jni/catsmoker_spoof.c` (full flavor only, like this class).
 *
 * What it deliberately does not do:
 * - No writes anywhere: the hooks answer reads and pass every unhandled call to the real
 *   function. A process that never receives a profile installs no hooks at all.
 * - No fabricated answers: a key the profile does not carry falls through to the device's own
 *   value, and a long value is truncated exactly the way bionic truncates (91 characters).
 * - EGL strings (`eglQueryString`) are now spoofed alongside GL and Vulkan.
 *
 * Limits to carry honestly: a framework without the native API never calls `native_init`, so the
 * state mask reports no hooks and the Java half spoofs alone; the native `glGetString` hook is
 * installed when the GL library is loaded, so a process that already had GL mapped before the
 * module attached keeps the device's strings (also visible in the mask).
 */
internal object NativeSpoofChannel {

    /** The framework's native API was present and handed us a usable hook engine. */
    const val STATE_NATIVE_INIT = 1

    /** `__system_property_get` is hooked. */
    const val STATE_PROP_GET = 2

    /** `__system_property_read_callback` is hooked. */
    const val STATE_PROP_READ_CALLBACK = 4

    /** `__system_property_read` is hooked. */
    const val STATE_PROP_READ = 8

    /** Native `glGetString` in `libGLESv2.so` is hooked. */
    const val STATE_GL_GLES2 = 16

    /** A profile reached this process: hooks are installed and the tables carry it. */
    const val STATE_CONFIGURED = 32

    /** Native `glGetString` in `libGLESv1_CM.so` is hooked. */
    const val STATE_GL_GLES1 = 64

    /** Native Vulkan physical-device properties hooked in `libvulkan.so`. */
    const val STATE_VULKAN = 128

    /** Native `eglQueryString` in `libEGL.so` is hooked. */
    const val STATE_EGL = 256

    /**
     * Pushes the resolved profile into this process's native half.
     *
     * Empty [props] clears the native table and the GL strings, which is how an un-assigned
     * profile takes effect without unloading anything: the hooks stay installed and answer
     * pass-throughs, exactly as the Java hooks read an empty profile.
     *
     * Called once per config change — from `Application.attach` and from the config broadcast.
     * Never called in CatSmoker's own process: spoof code must never run there.
     */
    fun install(props: Map<String, String>) {
        if (applyImmediate(props)) applyVulkan(props)
    }

    /**
     * Applies the cheap in-memory tables synchronously (no subprocesses), returning true only
     * when the Vulkan keys need the expensive async probe. Callers on the target's main thread
     * can therefore publish the property/GL/EGL spoof immediately while keeping the probe off
     * `Application.attach`.
     */
    fun applyImmediate(props: Map<String, String>): Boolean {
        if (!NativeBridge.preloadFromClassLoader()) {
            // No bridge in this process (or no loader that can resolve it). The Java half still
            // spoofs, so this is a capability note, not a failure.
            log("bridge library unavailable — native property/GL hooks stay off")
            return false
        }
        val table = PropAliases.expandAliases(props.filterKeys(XposedConfig::isSystemProperty))
        val applied = nativeSetSpoofProps(renderProps(table))
        nativeSetAliasRules(renderRules())
        nativeSetGpuStrings(
            props[XposedConfig.KEY_GPU_VENDOR],
            props[XposedConfig.KEY_GPU_RENDERER],
            props[XposedConfig.KEY_GPU_VERSION],
            props[XposedConfig.KEY_GPU_EXTENSIONS]
        )
        nativeSetEglStrings(
            props[XposedConfig.KEY_EGL_VENDOR],
            props[XposedConfig.KEY_EGL_VERSION],
            props[XposedConfig.KEY_EGL_EXTENSIONS],
            props[XposedConfig.KEY_EGL_CLIENT_APIS]
        )

        val needsVulkanProbe = when {
            !hasVulkanSpoofKeys(props) -> {
                clearVulkan()
                false
            }
            else -> {
                val cached = vulkanLiveCache
                if (cached == null) {
                    // Do not leave a previous profile's Vulkan values visible while the probe runs.
                    clearVulkan()
                    true
                } else {
                    applyVulkanFields(props, cached)
                    false
                }
            }
        }

        val dropped = if (applied < table.size) " (dropped ${table.size - applied})" else ""
        log("state=${describe(nativeChannelState())} props=$applied/${table.size}$dropped")

        // Evidence from inside this process: what a native reader gets for the key every
        // rendered profile answers. Both sides are logged — the check is the comparison,
        // never a claim that the hook worked.
        if (applied > 0 && table.containsKey(MODEL_KEY)) {
            log("probe $MODEL_KEY src=${table[MODEL_KEY]} seen=${nativeProbeProperty(MODEL_KEY)}")
        }
        return needsVulkanProbe
    }

    /**
     * Resolves the Vulkan probe and applies the deferred Vulkan fields. [isStillCurrent] lets
     * the caller drop a stale result when a newer profile arrived while the probe was running.
     */
    fun applyVulkan(props: Map<String, String>, isStillCurrent: () -> Boolean = { true }) {
        if (!hasVulkanSpoofKeys(props)) {
            if (isStillCurrent()) clearVulkan()
            return
        }
        val live = resolveVulkanLive()
        if (!isStillCurrent()) return
        applyVulkanFields(props, live)
    }

    private fun hasVulkanSpoofKeys(props: Map<String, String>): Boolean =
        !props[XposedConfig.KEY_VULKAN_MODEL].isNullOrBlank() ||
            !props[XposedConfig.KEY_VULKAN_VERSION].isNullOrBlank() ||
            (props[XposedConfig.KEY_VULKAN_VENDOR_ID]?.toIntOrNull() ?: 0) != 0 ||
            (props[XposedConfig.KEY_VULKAN_DEVICE_ID]?.toIntOrNull() ?: 0) != 0

    private fun clearVulkan() {
        nativeSetVulkanModel(null)
        nativeSetVulkanVersion(null)
        nativeSetVulkanIds(0, 0)
    }

    private fun applyVulkanFields(props: Map<String, String>, live: Boolean) {
        if (live) {
            nativeSetVulkanModel(props[XposedConfig.KEY_VULKAN_MODEL])
            nativeSetVulkanVersion(props[XposedConfig.KEY_VULKAN_VERSION])
            nativeSetVulkanIds(
                props[XposedConfig.KEY_VULKAN_VENDOR_ID]?.toIntOrNull() ?: 0,
                props[XposedConfig.KEY_VULKAN_DEVICE_ID]?.toIntOrNull() ?: 0
            )
        } else {
            clearVulkan()
            log("Vulkan not live — Vulkan spoof keys skipped")
        }
    }

    /**
     * `key=value` lines, one per entry — the grammar `catsmoker_spoof.c` splits on. Entries whose
     * key/value carry a newline or `=` (which would forge a line or break parsing) are rejected.
     */
    internal fun renderProps(table: Map<String, String>): String =
        table.entries
            .filter { (key, value) ->
                key.isNotBlank() && value.isNotEmpty() &&
                    key.none { it == '=' || it == '\n' || it == '\r' } &&
                    value.none { it == '=' || it == '\n' || it == '\r' }
            }
            .joinToString("\n") { "${it.key}=${it.value}" }

    /** `prefix|suffix=canonical` lines — the alias rules the native lookup applies. */
    internal fun renderRules(): String =
        PropAliases.SUFFIX.joinToString("\n") { "${it.prefix}|${it.suffix}=${it.canonical}" }

    /** Human-readable [state] for logs and field reports; bits this build does not know are ignored. */
    internal fun describe(state: Int): String {
        val names = mutableListOf<String>()
        if (state and STATE_NATIVE_INIT != 0) names.add("native_api")
        if (state and STATE_PROP_GET != 0) names.add("prop_get")
        if (state and STATE_PROP_READ_CALLBACK != 0) names.add("prop_read_callback")
        if (state and STATE_PROP_READ != 0) names.add("prop_read")
        if (state and STATE_GL_GLES2 != 0) names.add("gl_gles2")
        if (state and STATE_GL_GLES1 != 0) names.add("gl_gles1")
        if (state and STATE_EGL != 0) names.add("egl")
        if (state and STATE_VULKAN != 0) names.add("vulkan")
        if (state and STATE_CONFIGURED != 0) names.add("configured")
        return if (names.isEmpty()) "none" else names.joinToString("+")
    }

    /** Replaces the native property table; returns how many entries the native side stored. */
    private external fun nativeSetSpoofProps(blob: String): Int

    /** Replaces the native alias rules; returns how many rules the native side stored. */
    private external fun nativeSetAliasRules(blob: String): Int

    /** Sets the spoofed GL strings; null leaves that string to the device. */
    private external fun nativeSetGpuStrings(vendor: String?, renderer: String?, version: String?, extensions: String?)

    /** Sets the spoofed EGL strings; null leaves that string to the device. */
    private external fun nativeSetEglStrings(vendor: String?, version: String?, extensions: String?, clientApis: String?)

    /** Sets the spoofed Vulkan physical-device name; null leaves it to the device. */
    private external fun nativeSetVulkanModel(model: String?)

    /** Sets the spoofed Vulkan API version (parsed from "major.minor.patch"); null/blank leaves it. */
    private external fun nativeSetVulkanVersion(version: String?)

    /** Sets the spoofed Vulkan vendor/device IDs; 0 leaves them to the device. */
    private external fun nativeSetVulkanIds(vendorId: Int, deviceId: Int)

    /** The state bitmask above, read from the library itself. */
    private external fun nativeChannelState(): Int

    /**
     * What a native property read returns *in this process* for [key], or null when the process
     * has no such property. Goes through the same hooked entry point a target's own native code
     * would, which makes it evidence rather than a self-report.
     */
    private external fun nativeProbeProperty(key: String): String?

    /** The identity key a rendered profile normally answers; absent ⇒ nothing to probe. */
    private const val MODEL_KEY = "ro.product.model"

    /** A process must not block the spoof install path forever. */
    private const val COMMAND_TIMEOUT_SECONDS = 5L

    /** Hard ceiling for probe output; enough for the native lines we parse, never unbounded. */
    private const val COMMAND_OUTPUT_LIMIT_BYTES = 64 * 1024

    private const val TAG = "CatsmokerNative"

    /** Logcat for the app-side log; Xposed log too, where a field report can reach it. */
    private fun log(message: String) {
        Log.i(TAG, message)
        ignoreFailure { XposedBridge.log("$TAG: $message") }
    }

    /**
     * Whether Vulkan appears to be a live graphics API on this device. Read-only: checks
     * SurfaceFlinger's `vulkan_renderengine` flag, the `cmd gpu vkjson` service, and the
     * `ro.hardware.vulkan` prop plus `libvulkan.so` presence. No Vulkan calls are made.
     */
    /** Cached for the life of the process: the graphics HAL cannot change under a running game. */
    @Volatile
    private var vulkanLiveCache: Boolean? = null
    private val vulkanProbeLock = Any()

    private fun resolveVulkanLive(): Boolean {
        vulkanLiveCache?.let { return it }
        return synchronized(vulkanProbeLock) {
            vulkanLiveCache ?: detectVulkanLive().also { vulkanLiveCache = it }
        }
    }

    private fun detectVulkanLive(): Boolean {
        // 1. SurfaceFlinger compositor flag.
        val sf = captureCommandOutput("dumpsys", "SurfaceFlinger")
        val vulkanEngine = runCatching {
            sf.lines().firstOrNull { it.trim().startsWith("vulkan_renderengine:") }
                ?.substringAfter("vulkan_renderengine:")
                ?.trim()
        }.getOrNull()
        when (vulkanEngine) {
            "true" -> return true
            "false" -> return false
        }

        // 2. Vulkan GPU service reachable.
        val vk = captureCommandOutput("cmd", "gpu", "vkjson")
        if (vk.isNotBlank() && !vk.contains("Failure") && !vk.contains("error")) return true

        // 3. Fall back: Vulkan library present and a hardware Vulkan string reported.
        val libPresent = listOf(
            "/system/lib64/libvulkan.so",
            "/system/lib/libvulkan.so",
            "/vendor/lib64/libvulkan.so",
            "/vendor/lib/libvulkan.so",
            "/odm/lib64/libvulkan.so",
            "/odm/lib/libvulkan.so"
        ).any { java.io.File(it).exists() }
        val hwVulkan = captureCommandOutput("getprop", "ro.hardware.vulkan").trim()
        return libPresent && hwVulkan.isNotBlank()
    }

    private fun captureCommandOutput(vararg command: String): String {
        val process = try {
            ProcessBuilder(*command)
                .redirectErrorStream(true)
                .start()
        } catch (_: Exception) {
            return ""
        }
        // Drain stdout on a daemon thread before waiting: a probe that writes more than the
        // pipe buffer would otherwise block the child until the timeout expires. The sink is
        // capped hard so a misbehaving command cannot balloon this process's heap.
        val output = StringBuffer()
        var total = 0
        val reader = Thread {
            try {
                process.inputStream.use { input ->
                    val buffer = ByteArray(4096)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        val remaining = COMMAND_OUTPUT_LIMIT_BYTES - total
                        if (remaining > 0) {
                            val take = minOf(read, remaining)
                            output.append(String(buffer, 0, take, Charsets.UTF_8))
                            total += take
                        }
                        // Past the cap we keep reading and discarding so the child never blocks
                        // on a full pipe.
                    }
                }
            } catch (_: Exception) {
            }
        }.apply {
            isDaemon = true
            start()
        }
        return try {
            val finished = process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                ignoreFailure { process.outputStream.close() }
                ignoreFailure { process.inputStream.close() }
                ""
            } else {
                reader.join(1_000)
                output.toString()
            }
        } catch (_: Exception) {
            ""
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
            }
            ignoreFailure { process.outputStream.close() }
            ignoreFailure { process.inputStream.close() }
        }
    }
}
