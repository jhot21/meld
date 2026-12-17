package me.jhot.meld.service

import android.annotation.SuppressLint
import android.os.IBinder
import me.jhot.meld.IShizukuService

/**
 * AudioSystem.DEVICE_OUT_* values for wired headset, wired headphone, USB device, line, SPDIF
 * (line digital) and USB headset.
 */
internal val WIRED_OUTPUT_DEVICES = intArrayOf(0x4, 0x8, 0x4000, 0x20000, 0x80000, 0x4000000)

/**
 * Runs inside Shizuku's process with ADB-level permissions.
 * Launched via Shizuku.bindUserService — not started directly by the app.
 */
class ShizukuService : IShizukuService.Stub() {

    override fun grantSecureSettings(packageName: String) {
        exec("pm", "grant", packageName, "android.permission.WRITE_SECURE_SETTINGS")
    }

    override fun putSettings(settings: List<me.jhot.meld.service.SettingChange>) {
        for (change in settings) {
            require(change.namespace in setOf("system", "secure", "global")) {
                "Invalid settings namespace: ${change.namespace}"
            }
            exec("settings", "put", change.namespace, change.key, change.value.toString())
        }
    }

    // Reflection targets a hidden API (setStreamVolumeIndexAS). This runs inside the Shizuku
    // service process as ADB UID (2000), which is exempt from hidden-API restrictions at runtime.
    override fun setMediaVolumeDirect(volume: Int) = setMediaIndex(volume, OUTPUT_DEVICES)

    override fun setWiredMediaVolumeDirect(volume: Int) = setMediaIndex(volume, WIRED_OUTPUT_DEVICES)

    @SuppressLint("BlockedPrivateApi")
    private fun setMediaIndex(volume: Int, devices: IntArray) {
        // Only reaches here when AudioManager.setStreamVolume did not reach the target (e.g. with
        // headphones plugged in), so set the native index directly.
        //
        // Android 16 added a 'muted' boolean between index and device; try 4-param first.
        try {
            val cls = Class.forName("android.media.AudioSystem")
            val streamMusic = 3
            val invoker: (Int) -> Unit = try {
                val m = cls.getDeclaredMethod(
                    "setStreamVolumeIndexAS",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                )
                val fn: (Int) -> Unit = { device -> m.invoke(null, streamMusic, volume, false, device) }
                fn
            } catch (_: NoSuchMethodException) {
                val m = cls.getDeclaredMethod(
                    "setStreamVolumeIndexAS",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                )
                val fn: (Int) -> Unit = { device -> m.invoke(null, streamMusic, volume, device) }
                fn
            }
            for (device in devices) {
                try { invoker(device) } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            android.util.Log.w("ShizukuService", "setMediaVolumeDirect failed: ${e.message}")
        }
    }

    // IAudioService is a hidden API; shell holds the MODIFY_AUDIO_SETTINGS_PRIVILEGED it requires.
    @SuppressLint("PrivateApi")
    override fun resetSoundDose(): Boolean = try {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "audio") as IBinder
        val audio = Class.forName("android.media.IAudioService\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val api = Class.forName("android.media.IAudioService")
        val getCsd = api.getMethod("getCsd")
        val setCsd = api.getMethod("setCsd", Float::class.javaPrimitiveType)
        resetAndVerifyDose(
            setCsdZero = { setCsd.invoke(audio, 0f) },
            getCsd = { getCsd.invoke(audio) as Float },
            sleep = { Thread.sleep(it) },
        )
    } catch (e: Exception) {
        android.util.Log.w("ShizukuService", "resetSoundDose failed: ${e.message}")
        false
    }

    override fun suspendPackages(packages: List<String>): List<String> =
        setSuspended(packages, suspended = true)

    override fun unsuspendPackages(packages: List<String>): List<String> =
        setSuspended(packages, suspended = false)

    /**
     * Rejects the whole call if any name is invalid: this runs as shell UID, so a
     * name that looks like an option or contains shell metacharacters must never
     * reach the command line. Packages are chunked at [SUSPEND_CHUNK_SIZE] per
     * `pm` invocation, looped here so the caller pays one bind/unbind.
     */
    private fun setSuspended(packages: List<String>, suspended: Boolean): List<String> {
        val subcommand = if (suspended) "suspend" else "unsuspend"
        val output = PackageNames.planChunks(packages, SUSPEND_CHUNK_SIZE).joinToString("\n") { chunk ->
            exec("pm", subcommand, *chunk.toTypedArray())
        }
        return PackageNames.parseConfirmed(output, suspended).toList()
    }

    override fun destroy() {
        System.exit(0)
    }

    companion object {
        // At most 50 packages per `pm suspend`/`pm unsuspend` invocation. The whole list is
        // still handled inside one bind; this only bounds the time each child process takes.
        private const val SUSPEND_CHUNK_SIZE = 50

        // Common output device type constants (AudioSystem / AudioManager).
        // These mirror the DEVICE_OUT_* values in android.media.AudioSystem.
        // We iterate all of them so whichever is currently active (wired headset,
        // BT A2DP, BLE, USB, speaker, etc.) gets the full volume index.
        private val OUTPUT_DEVICES = intArrayOf(
            0x1,        // DEVICE_OUT_EARPIECE
            0x2,        // DEVICE_OUT_SPEAKER
            0x4,        // DEVICE_OUT_WIRED_HEADSET
            0x8,        // DEVICE_OUT_WIRED_HEADPHONE
            0x80,       // DEVICE_OUT_BLUETOOTH_A2DP
            0x100,      // DEVICE_OUT_BLUETOOTH_A2DP_HEADPHONES
            0x200,      // DEVICE_OUT_BLUETOOTH_A2DP_SPEAKER
            0x400000,   // DEVICE_OUT_USB_HEADSET
            0x2000000,  // DEVICE_OUT_BLE_HEADSET
            0x4000000,  // DEVICE_OUT_BLE_BROADCAST
        )
    }

    /**
     * Executes a shell command and waits for it to finish.
     *
     * stdout and stderr are merged and drained on the same thread before waitFor().
     * This prevents pipe-buffer deadlocks — e.g. `cmd bluetooth_manager enable` always
     * prints at least two lines to stdout, and `pm grant` prints output on both success
     * and failure. Calling waitFor() without draining those streams can cause the child
     * process to block once the 64 KB pipe buffer fills, hanging the binder call
     * indefinitely (only rescued by the Shizuku 5 s timeout, which returns false and
     * silently skips the setting).
     */
    private fun exec(vararg cmd: String): String =
        ProcessBuilder(*cmd)
            .redirectErrorStream(true)
            .start()
            .run {
                val output = inputStream.readBytes().toString(Charsets.UTF_8)
                waitFor()
                output
            }
}
