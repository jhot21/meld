package me.jhot.meld.data.model

import androidx.room.TypeConverter
import com.google.gson.Gson

enum class RingerMode { SILENT, VIBRATE, SOUND }
enum class DndMode { OFF, PRIORITY_ONLY, ALARMS_ONLY, TOTAL_SILENCE }
enum class ImmersiveMode { OFF, STATUS_BAR, NAV_BAR, BOTH }
/** Pixel keyboard haptic strength; the ordinal is the `keyboard_vibration_intensity` value. */
enum class KeyboardVibration { OFF, LOW, MEDIUM, HIGH }
enum class LocationMode { OFF, HIGH_ACCURACY, BATTERY_SAVER, DEVICE_ONLY }

data class ModeSettings(
    val volumeNotification: Int? = null,
    val volumeMedia: Int? = null,
    val volumeMediaOverride: Boolean? = null,
    /** Keep resetting Android's sound dose so it never lowers media volume. */
    val preventVolumeDrop: Boolean? = null,
    /** Set [volumeMedia] again when wired headphones connect. */
    val reapplyVolumeOnHeadphones: Boolean? = null,
    val ringerMode: RingerMode? = null,
    val dnd: DndMode? = null,
    val brightness: Int? = null,
    val brightnessAuto: Boolean? = null,
    val displayTimeout: Int? = null,
    val screenRotation: Boolean? = null,
    val darkMode: Boolean? = null,
    val nightLight: Boolean? = null,
    val extraDim: Boolean? = null,
    val immersiveMode: ImmersiveMode? = null,
    val grayscale: Boolean? = null,
    val hapticFeedback: Boolean? = null,
    val keyboardVibrationIntensity: KeyboardVibration? = null,
    /**
     * Pre-intensity on/off value, only populated when reading old stored modes or backups (same
     * JSON name as before). [normalized] folds it into [keyboardVibrationIntensity]; read nothing else.
     */
    val keyboardVibration: Boolean? = null,
    val batterySaver: Boolean? = null,
    val locationMode: LocationMode? = null,
    val suspendedApps: List<String>? = null,
)

/**
 * Merges two ModeSettings — non-null values in [other] win over values in [this], except
 * [ModeSettings.suspendedApps], which is the distinct union of both sides (a mode can only
 * add blocks).
 */
fun ModeSettings.mergeWith(other: ModeSettings) = ModeSettings(
    volumeNotification = other.volumeNotification ?: volumeNotification,
    volumeMedia = other.volumeMedia ?: volumeMedia,
    volumeMediaOverride = other.volumeMediaOverride ?: volumeMediaOverride,
    preventVolumeDrop = other.preventVolumeDrop ?: preventVolumeDrop,
    reapplyVolumeOnHeadphones = other.reapplyVolumeOnHeadphones ?: reapplyVolumeOnHeadphones,
    ringerMode = other.ringerMode ?: ringerMode,
    dnd = other.dnd ?: dnd,
    brightness = other.brightness ?: brightness,
    brightnessAuto = other.brightnessAuto ?: brightnessAuto,
    displayTimeout = other.displayTimeout ?: displayTimeout,
    screenRotation = other.screenRotation ?: screenRotation,
    darkMode = other.darkMode ?: darkMode,
    nightLight = other.nightLight ?: nightLight,
    extraDim = other.extraDim ?: extraDim,
    immersiveMode = other.immersiveMode ?: immersiveMode,
    grayscale = other.grayscale ?: grayscale,
    hapticFeedback = other.hapticFeedback ?: hapticFeedback,
    keyboardVibrationIntensity = other.keyboardVibrationIntensity ?: keyboardVibrationIntensity,
    batterySaver = other.batterySaver ?: batterySaver,
    locationMode = other.locationMode ?: locationMode,
    suspendedApps = unionOrNull(suspendedApps, other.suspendedApps),
)

private fun unionOrNull(a: List<String>?, b: List<String>?): List<String>? =
    if (a == null && b == null) null else (a.orEmpty() + b.orEmpty()).distinct()

/**
 * Migrates the old on/off keyboard vibration to an intensity (on -> medium, off -> off) and drops
 * the legacy value. An explicit intensity wins. Apply wherever settings come from storage or a backup.
 */
fun ModeSettings.normalized(): ModeSettings {
    val legacy = keyboardVibration ?: return this
    return copy(
        keyboardVibrationIntensity = keyboardVibrationIntensity
            ?: if (legacy) KeyboardVibration.MEDIUM else KeyboardVibration.OFF,
        keyboardVibration = null,
    )
}

/** Clears [ModeSettings.suspendedApps], used to keep the Default mode from contributing any. */
fun ModeSettings.withoutSuspendedApps(): ModeSettings = copy(suspendedApps = null)

class ModeSettingsConverter {
    // NOTE: Gson silently nullifies unknown enum values during deserialization
    // (e.g. a value from a future app version). Affected fields will appear as
    // null in ModeSettings, which mergeWith treats as "unset". This is safe but
    // can produce surprising results if enum names change between app versions.
    private val gson = Gson()

    @TypeConverter
    fun fromJson(json: String?): ModeSettings =
        if (json == null) ModeSettings() else gson.fromJson(json, ModeSettings::class.java).normalized()

    @TypeConverter
    fun toJson(settings: ModeSettings?): String? = settings?.let { gson.toJson(it) }
}
