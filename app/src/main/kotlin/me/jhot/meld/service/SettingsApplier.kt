package me.jhot.meld.service

import android.app.NotificationManager
import android.content.Context
import android.content.ContentResolver
import android.media.AudioManager
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.jhot.meld.data.model.*

private const val TAG = "SettingsApplier"
private const val KEY_KEYBOARD_VIBRATION = "keyboard_vibration_enabled"

// Pixels manage keyboard haptics through an intensity (0 = off, 1..3 = low..high); the legacy
// on/off key is still written for other devices.
private const val KEY_KEYBOARD_VIBRATION_INTENSITY = "keyboard_vibration_intensity"
private const val SUSPENSION_RETRY_MS = 10_000L
private const val SUSPENSION_RETRY_MAX_MS = 300_000L
private const val SUSPENSION_RETRY_MAX_SHIFT = 5

class SettingsApplier(
    private val context: Context,
    private val permissionChecker: PermissionChecker,
    private val overrideSessionStore: OverrideSessionStore,
    private val applicationScope: CoroutineScope,
    private val reconciler: SuspensionReconciler,
    private val hasShizuku: () -> Boolean,
    private val recordedPackages: () -> Set<String>,
    private val onBlockedChanged: (Set<String>) -> Unit,
    private val scheduleRetry: (Long) -> Unit,
    private val soundDoseKeeper: SoundDoseKeeper,
) {
    private val pendingSecureSettings = Channel<List<SettingChange>>(Channel.CONFLATED)
    private val pendingMediaVolume = Channel<Int>(Channel.CONFLATED)
    private val pendingWiredMediaVolume = Channel<Int>(Channel.CONFLATED)
    private val pendingSuspendedPackages = Channel<Set<String>>(Channel.CONFLATED)

    private var retryCount = 0

    private val _blockingUnavailable = MutableStateFlow(
        !hasShizuku() && recordedPackages().isNotEmpty(),
    )

    /** True while apps are wanted blocked or still recorded but Shizuku cannot apply the change. */
    val blockingUnavailable: StateFlow<Boolean> = _blockingUnavailable.asStateFlow()

    init {
        applicationScope.launch {
            for (changes in pendingSecureSettings) {
                try {
                    val ok = ShizukuGranter.putSettings(changes)
                    if (!ok) Log.w(TAG, "Shizuku putSettings failed for ${changes.size} change(s)")
                } catch (e: Exception) {
                    Log.e(TAG, "Unexpected error in putSettings consumer", e)
                }
            }
        }
        applicationScope.launch {
            for (volume in pendingMediaVolume) {
                try {
                    val ok = ShizukuGranter.setMediaVolumeDirect(volume)
                    if (!ok) Log.w(TAG, "Shizuku setMediaVolumeDirect($volume) failed")
                } catch (e: Exception) {
                    Log.e(TAG, "Unexpected error in setMediaVolumeDirect consumer", e)
                }
            }
        }
        applicationScope.launch {
            for (volume in pendingWiredMediaVolume) {
                try {
                    val ok = ShizukuGranter.setWiredMediaVolumeDirect(volume)
                    if (!ok) Log.w(TAG, "Shizuku setWiredMediaVolumeDirect($volume) failed")
                } catch (e: Exception) {
                    Log.e(TAG, "Unexpected error in setWiredMediaVolumeDirect consumer", e)
                }
            }
        }
        applicationScope.launch {
            // Seed from the record before the first pass so a no-op reconcile does not notify.
            var lastNotified: Set<String>? = null
            for (target in pendingSuspendedPackages) {
                try {
                    if (lastNotified == null) lastNotified = recordedPackages()
                    when (val outcome = reconciler.reconcile(target)) {
                        is ReconcileOutcome.Done -> {
                            if (outcome.blocked != lastNotified) {
                                onBlockedChanged(outcome.blocked)
                                lastNotified = outcome.blocked
                            }
                            if (outcome.uncertain) {
                                scheduleRetry(nextRetryDelay())
                            } else {
                                retryCount = 0
                            }
                        }
                        // A failed record write is worth retrying: the pass did not finish.
                        is ReconcileOutcome.Aborted -> scheduleRetry(nextRetryDelay())
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Unexpected error in suspension consumer", e)
                    scheduleRetry(nextRetryDelay())
                }
            }
        }
    }

    /** Capped exponential backoff, shared by uncertain, aborted and failed passes. */
    private fun nextRetryDelay(): Long {
        val shift = retryCount.coerceAtMost(SUSPENSION_RETRY_MAX_SHIFT)
        if (retryCount < SUSPENSION_RETRY_MAX_SHIFT) retryCount++
        return minOf(SUSPENSION_RETRY_MS shl shift, SUSPENSION_RETRY_MAX_MS)
    }

    fun apply(settings: ModeSettings) {
        // First, so a failure in any other setting cannot leave the protection in the wrong state.
        soundDoseKeeper.setWanted(settings.preventVolumeDrop == true)
        applyMediaVolumeWithOverride(settings)
        if (permissionChecker.canWriteSettings()) {
            applyWriteSettings(settings)
        }
        if (permissionChecker.canWriteNotificationPolicy()) {
            applyDnd(settings)
        }
        val shizukuChanges = mutableListOf<SettingChange>()
        if (permissionChecker.canWriteSecureSettings()) {
            shizukuChanges += applySecureSettings(settings)
        }
        if (shizukuChanges.isNotEmpty()) {
            pendingSecureSettings.trySend(shizukuChanges)
        }

        val target = (settings.suspendedApps ?: emptyList()).toSet()
        val shizukuAvailable = hasShizuku()
        _blockingUnavailable.value =
            !shizukuAvailable && (target.isNotEmpty() || recordedPackages().isNotEmpty())
        if (shizukuAvailable) {
            pendingSuspendedPackages.trySend(target)
        }
    }

    /**
     * A new headphone connection makes Android switch to that output's saved level. Deliberately
     * ignores the override session: the connection is a new event, and the override holds again after.
     */
    fun reapplyHeadphoneVolume(settings: ModeSettings) {
        if (settings.reapplyVolumeOnHeadphones != true) return
        if (!permissionChecker.canWriteSettings()) return
        // A fallback to every output would make the speaker jump on unplug.
        settings.volumeMedia?.let { setMediaVolume(it, pendingWiredMediaVolume) }
    }

    // ---- Media volume override logic ----------------------------------------

    private fun applyMediaVolumeWithOverride(settings: ModeSettings) {
        if (!permissionChecker.canWriteSettings()) return

        val overrideActive = settings.volumeMediaOverride == true

        when {
            !overrideActive && overrideSessionStore.isActive() -> {
                overrideSessionStore.clear()
                settings.volumeMedia?.let { setMediaVolume(it) }
            }
            overrideActive && !overrideSessionStore.isActive() -> {
                settings.volumeMedia?.let { setMediaVolume(it) }
                overrideSessionStore.setActive()
            }
            overrideActive && overrideSessionStore.isActive() -> {
            }
            else -> {
                settings.volumeMedia?.let { setMediaVolume(it) }
            }
        }
    }

    private fun setMediaVolume(volume: Int, fallback: Channel<Int> = pendingMediaVolume) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == volume) return
        // Set through AudioService so its Java state and the native layer stay in sync.
        // A direct native call via setStreamVolumeIndexAS causes AudioService to detect the
        // discrepancy and sync back to its cached value, fighting the change.
        // Safe-media-volume may cap this on headphone outputs; if the target wasn't reached,
        // the Shizuku fallback sets the native level directly.
        am.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0)
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) != volume && ShizukuGranter.hasPermission()) {
            fallback.trySend(volume)
        }
    }

    // ---- WRITE_SETTINGS settings --------------------------------------------

    private fun applyWriteSettings(settings: ModeSettings) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val resolver = context.contentResolver

        settings.volumeNotification?.let {
            if (am.getStreamVolume(AudioManager.STREAM_NOTIFICATION) != it) {
                am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, it, 0)
            }
        }

        settings.ringerMode?.let {
            val mode = when (it) {
                RingerMode.SILENT -> AudioManager.RINGER_MODE_SILENT
                RingerMode.VIBRATE -> AudioManager.RINGER_MODE_VIBRATE
                RingerMode.SOUND -> AudioManager.RINGER_MODE_NORMAL
            }
            if (am.ringerMode != mode) am.ringerMode = mode
        }

        settings.brightnessAuto?.let { auto ->
            val value = if (auto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                        else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            resolver.putSystemIntIfChanged(Settings.System.SCREEN_BRIGHTNESS_MODE, value)
        }

        if (settings.brightnessAuto != true) {
            settings.brightness?.let {
                resolver.putSystemIntIfChanged(Settings.System.SCREEN_BRIGHTNESS, it.coerceIn(0, 255))
            }
        }

        settings.displayTimeout?.let {
            resolver.putSystemIntIfChanged(Settings.System.SCREEN_OFF_TIMEOUT, it * 60 * 1000)
        }

        settings.screenRotation?.let {
            resolver.putSystemIntIfChanged(Settings.System.ACCELEROMETER_ROTATION, if (it) 1 else 0)
        }

        settings.hapticFeedback?.let {
            resolver.putSystemIntIfChanged(Settings.System.HAPTIC_FEEDBACK_ENABLED, if (it) 1 else 0)
        }
    }

    // ---- ACCESS_NOTIFICATION_POLICY -----------------------------------------

    private fun applyDnd(settings: ModeSettings) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        settings.dnd?.let {
            val filter = when (it) {
                DndMode.OFF -> NotificationManager.INTERRUPTION_FILTER_ALL
                DndMode.PRIORITY_ONLY -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
                DndMode.ALARMS_ONLY -> NotificationManager.INTERRUPTION_FILTER_ALARMS
                DndMode.TOTAL_SILENCE -> NotificationManager.INTERRUPTION_FILTER_NONE
            }
            if (nm.currentInterruptionFilter != filter) nm.setInterruptionFilter(filter)
        }
    }

    // ---- WRITE_SECURE_SETTINGS settings — returns pending Shizuku writes ----

    private fun applySecureSettings(settings: ModeSettings): List<SettingChange> {
        val resolver = context.contentResolver
        val pending = mutableListOf<SettingChange>()

        settings.darkMode?.let {
            resolver.putSecureIntIfChanged("ui_night_mode", if (it) 2 else 1)
        }

        settings.nightLight?.let {
            resolver.putSecureIntIfChanged("night_display_activated", if (it) 1 else 0)
        }

        settings.extraDim?.let { enable ->
            val value = if (enable) 1 else 0
            try {
                Settings.Secure.putInt(resolver, "reduce_bright_colors_activated", value)
            } catch (e: SecurityException) {
                if (ShizukuGranter.hasPermission()) {
                    pending += SettingChange("secure", "reduce_bright_colors_activated", value)
                }
            }
        }

        settings.immersiveMode?.let {
            val value = when (it) {
                ImmersiveMode.OFF -> ""
                ImmersiveMode.STATUS_BAR -> "immersive.status=*"
                ImmersiveMode.NAV_BAR -> "immersive.navigation=*"
                ImmersiveMode.BOTH -> "immersive.full=*"
            }
            resolver.putGlobalStringIfChanged("policy_control", value)
        }

        settings.grayscale?.let {
            val enabledValue = if (it) 1 else 0
            resolver.putSecureIntIfChanged("accessibility_display_daltonizer_enabled", enabledValue)
            if (it && Settings.Secure.getInt(resolver, "accessibility_display_daltonizer", -1) != 0) {
                Settings.Secure.putInt(resolver, "accessibility_display_daltonizer", 0)
            }
        }

        settings.keyboardVibrationIntensity?.let { level ->
            val writes = listOf(
                KEY_KEYBOARD_VIBRATION to if (level == KeyboardVibration.OFF) 0 else 1,
                KEY_KEYBOARD_VIBRATION_INTENSITY to level.ordinal,
            )
            for ((key, value) in writes) {
                try {
                    if (Settings.System.getInt(resolver, key, -1) != value) {
                        Settings.System.putInt(resolver, key, value)
                    }
                } catch (e: Exception) {
                    if (ShizukuGranter.hasPermission()) {
                        pending += SettingChange("system", key, value)
                    }
                }
            }
        }

        settings.batterySaver?.let {
            resolver.putGlobalIntIfChanged("low_power", if (it) 1 else 0)
        }

        settings.locationMode?.let {
            val value = when (it) {
                LocationMode.OFF -> 0
                LocationMode.BATTERY_SAVER -> 2
                LocationMode.DEVICE_ONLY -> 1
                LocationMode.HIGH_ACCURACY -> 3
            }
            resolver.putSecureIntIfChanged("location_mode", value)
        }

        return pending
    }

    // ---- ContentResolver helpers -------------------------------------------

    private fun ContentResolver.putSystemIntIfChanged(key: String, value: Int) {
        if (Settings.System.getInt(this, key, -1) != value) {
            Settings.System.putInt(this, key, value)
        }
    }

    private fun ContentResolver.putSecureIntIfChanged(key: String, value: Int) {
        if (Settings.Secure.getInt(this, key, -1) != value) {
            Settings.Secure.putInt(this, key, value)
        }
    }

    private fun ContentResolver.putGlobalIntIfChanged(key: String, value: Int) {
        if (Settings.Global.getInt(this, key, -1) != value) {
            Settings.Global.putInt(this, key, value)
        }
    }

    private fun ContentResolver.putGlobalStringIfChanged(key: String, value: String) {
        if (Settings.Global.getString(this, key) != value) {
            Settings.Global.putString(this, key, value)
        }
    }
}
