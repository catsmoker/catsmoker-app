package com.catsmoker.app.screens.spoofing.tools

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MagiskModuleBuilderTest {

    private fun spec(companionApk: File? = null) = MagiskModuleBuilder.ModuleSpec(
        systemProperties = mapOf("ro.product.model" to "SM-S948B"),
        versionName = "1.0.0",
        versionCode = 1,
        profileName = "Test",
        spoofedModel = "SM-S948B",
        companionApk = companionApk
    )

    private fun entries(spec: MagiskModuleBuilder.ModuleSpec): Pair<Map<String, ByteArray>, List<String>> {
        val out = ByteArrayOutputStream()
        val written = MagiskModuleBuilder.write(out, spec)
        val archive = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                archive[entry.name] = zip.readBytes()
            }
        }
        return archive to written
    }

    @Test
    fun webApiNeverUsesPrintfBOrRawValueInSed() {
        val (archive, _) = entries(spec())
        val script = String(archive.getValue("webroot/cgi-bin/api.sh"), Charsets.UTF_8)

        assertFalse(script.contains("printf '%b'"))
        assertFalse(script.contains("urldecode()"))
        assertFalse(script.contains("grep -Eq"))
        assertFalse(script.contains("sed -i \"s|^\$KEY=.*|\$KEY=\$VALUE|\""))

        // The whole value is validated with shell case patterns and length caps.
        assertTrue(script.contains("case \"\$VALUE\" in"))
        assertTrue(script.contains("*[!A-Za-z0-9._%+-]*"))
        assertTrue(script.contains("*[!A-Za-z0-9._\\(\\)\\ -]*"))
        assertTrue(script.contains("[ \"\${#VALUE}\" -gt 192 ]"))
        assertTrue(script.contains("[ \"\${#VALUE}\" -gt 64 ]"))
        // Sed metacharacters are escaped via SAFE and only SAFE is interpolated.
        assertTrue(script.contains("SAFE=\$(printf '%s' \"\$VALUE\" | sed 's/[\\\\&|]/\\\\&/g')"))
        assertTrue(script.contains("sed -i \"s|^\$KEY=.*|\$KEY=\$SAFE|\" \"\$PROP\""))
        assertTrue(script.contains("description=Spoofs this device as \$SAFE"))
    }

    @Test
    fun companionApkIsStreamedFromFileAndListed() {
        val apk = File.createTempFile("catsmoker-apk-", ".bin")
        try {
            val payload = ByteArray(64 * 1024) { (it * 31).toByte() }
            apk.writeBytes(payload)
            val (archive, written) = entries(spec(companionApk = apk))

            assertArrayEquals(payload, archive.getValue(MagiskModuleBuilder.COMPANION_APK_NAME))
            assertTrue(MagiskModuleBuilder.COMPANION_APK_NAME in written)
        } finally {
            apk.delete()
        }
    }

    @Test
    fun modulePropSanitizesVersionAndModel() {
        val dirty = spec().copy(
            versionName = "1.0=x\\y\nbad\u0001",
            spoofedModel = "Model=X\\Y\u0002"
        )
        val (archive, _) = entries(dirty)
        val prop = String(archive.getValue("module.prop"), Charsets.UTF_8)
        val lines = prop.lines().filter { it.isNotEmpty() }

        assertTrue(lines.all { line -> line.count { it == '=' } == 1 })
        assertFalse(prop.contains("=") && prop.lines().any { it.startsWith("version=") && '=' in it.removePrefix("version=") })
        assertFalse(prop.contains("\\"))
        assertFalse(prop.any { it.isISOControl() && it != '\n' })
        assertTrue(prop.contains("description=Spoofs this device's model as Model X Y"))
    }

    @Test
    fun missingCompanionFileIsOmitted() {
        val missing = File("does-not-exist-${System.nanoTime()}.apk")
        val (archive, written) = entries(spec(companionApk = missing))

        assertFalse(MagiskModuleBuilder.COMPANION_APK_NAME in archive)
        assertFalse(MagiskModuleBuilder.COMPANION_APK_NAME in written)
        assertFalse(written.lastOrNull() == MagiskModuleBuilder.COMPANION_APK_NAME)
    }
}
