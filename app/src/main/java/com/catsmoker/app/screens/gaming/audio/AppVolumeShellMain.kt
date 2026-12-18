package com.catsmoker.app.screens.gaming.audio

import android.os.IBinder
import java.lang.reflect.InvocationTargetException

/** Uses the running Samsung stub's signatures; no firmware-specific transaction numbers. */
object AppVolumeShellMain {
    @JvmStatic
    fun main(args: Array<String>) {
        try {
            execute(args)
        } catch (e: InvocationTargetException) {
            println(if (e.targetException is SecurityException) "DENIED" else "FAILED")
        } catch (_: ReflectiveOperationException) {
            println("UNSUPPORTED")
        } catch (_: SecurityException) {
            println("DENIED")
        } catch (_: Exception) {
            println("FAILED")
        }
    }

    private fun execute(args: Array<String>) {
        require(args.size == 2 || args.size == 4)
        val uid = args[1].toInt()
        require(uid >= 10000)
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "audio") as? IBinder
        if (binder == null) {
            println("UNAVAILABLE")
            return
        }
        val service = Class.forName("android.media.IAudioService")
        val proxy = Class.forName("android.media.IAudioService\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val int = Int::class.javaPrimitiveType
        val read = service.getMethod("getAppVolume", int)
        val write = service.getMethod("setAppVolume", int, int, String::class.java)
        val current = read.invoke(proxy, uid) as Int
        require(current in 0..100)
        if (args.size == 2) {
            println("READ $current")
            return
        }
        val expected = args[2].toInt()
        val requested = args[3].toInt()
        require(expected in 0..100 && requested in 0..100)
        if (current != expected) {
            println("CHANGED $current")
            return
        }
        if (current != requested) write.invoke(proxy, uid, requested, args[0])
        val observed = read.invoke(proxy, uid) as Int
        println(if (observed == requested) "VERIFIED $observed" else "FAILED $observed")
    }
}
