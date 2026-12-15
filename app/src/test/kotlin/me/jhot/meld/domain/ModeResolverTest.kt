package me.jhot.meld.domain

import me.jhot.meld.data.model.*
import org.junit.Assert.*
import org.junit.Test

class ModeResolverTest {

    private fun mode(
        id: Long,
        priority: Int,
        isDefault: Boolean = false,
        settings: ModeSettings = ModeSettings(),
    ) = Mode(id = id, name = "mode$id", isDefault = isDefault, priority = priority, settings = settings)

    @Test
    fun noModesAtAll_returnsEmptySettings() {
        val result = ModeResolver.resolve(emptyList(), emptySet(), emptyMap())
        assertEquals(ModeSettings(), result)
    }

    @Test
    fun ungroupedMode_alwaysMergesIn() {
        val home = mode(1, 10, settings = ModeSettings(volumeMedia = 7, darkMode = true))
        val result = ModeResolver.resolve(listOf(home), setOf(1L), emptyMap())
        assertEquals(7, result.volumeMedia)
        assertEquals(true, result.darkMode)
    }

    @Test
    fun twoModesInSameGroup_highestPriorityWins() {
        val home = mode(1, 10, settings = ModeSettings(volumeMedia = 5, darkMode = true))
        val work = mode(2, 50, settings = ModeSettings(volumeMedia = 8))
        val groups = mapOf(1L to listOf(100L), 2L to listOf(100L))
        val result = ModeResolver.resolve(listOf(home, work), setOf(1L, 2L), groups)
        assertEquals(8, result.volumeMedia)
        assertNull(result.darkMode)
    }

    @Test
    fun modesInDifferentGroups_bothIncluded() {
        val loud = mode(1, 50, settings = ModeSettings(ringerMode = RingerMode.SOUND))
        val work = mode(2, 50, settings = ModeSettings(darkMode = false))
        val groups = mapOf(1L to listOf(100L), 2L to listOf(200L))
        val result = ModeResolver.resolve(listOf(loud, work), setOf(1L, 2L), groups)
        assertEquals(RingerMode.SOUND, result.ringerMode)
        assertEquals(false, result.darkMode)
    }

    @Test
    fun modeInTwoGroups_winsOne_losesOther_isIncluded() {
        val home = mode(1, 10, settings = ModeSettings(volumeMedia = 5))
        val work = mode(2, 50, settings = ModeSettings(volumeMedia = 8))
        val loud = mode(3, 30, settings = ModeSettings(ringerMode = RingerMode.SOUND, darkMode = true))
        val groups = mapOf(1L to listOf(100L), 2L to listOf(100L), 3L to listOf(100L, 200L))
        val result = ModeResolver.resolve(listOf(home, work, loud), setOf(1L, 2L, 3L), groups)
        assertEquals(8, result.volumeMedia)
        assertEquals(RingerMode.SOUND, result.ringerMode)
        assertEquals(true, result.darkMode)
    }

    @Test
    fun modeInTwoGroups_losesBoth_isExcluded() {
        val work = mode(1, 50, settings = ModeSettings(volumeMedia = 8))
        val loud = mode(2, 90, settings = ModeSettings(ringerMode = RingerMode.SOUND))
        val loser = mode(3, 10, settings = ModeSettings(darkMode = true))
        val groups = mapOf(1L to listOf(100L), 2L to listOf(200L), 3L to listOf(100L, 200L))
        val result = ModeResolver.resolve(listOf(work, loud, loser), setOf(1L, 2L, 3L), groups)
        assertNull(result.darkMode)
    }

    @Test
    fun equalPriority_ungroupedModeWinsTieOverGroupedMode() {
        val grouped = mode(1, 50, settings = ModeSettings(darkMode = false))
        val ungrouped = mode(2, 50, settings = ModeSettings(darkMode = true))
        val groups = mapOf(1L to listOf(100L))
        val result = ModeResolver.resolve(listOf(grouped, ungrouped), setOf(1L, 2L), groups)
        assertEquals(true, result.darkMode)
    }

    @Test
    fun defaultMode_alwaysBase_withNoActiveModes() {
        val default = mode(1, 0, isDefault = true, settings = ModeSettings(darkMode = false, brightness = 100))
        val result = ModeResolver.resolve(listOf(default), emptySet(), emptyMap())
        assertEquals(false, result.darkMode)
        assertEquals(100, result.brightness)
    }

    @Test
    fun defaultMode_overwrittenByActiveGroupedMode() {
        val default = mode(1, 0, isDefault = true, settings = ModeSettings(darkMode = false, brightness = 100))
        val work = mode(2, 50, settings = ModeSettings(darkMode = true))
        val groups = mapOf(2L to listOf(100L))
        val result = ModeResolver.resolve(listOf(default, work), setOf(2L), groups)
        assertEquals(true, result.darkMode)
        assertEquals(100, result.brightness)
    }

    @Test
    fun defaultMode_idInActiveModeIds_stillExcludedFromWorkingSet() {
        val default = mode(1, 0, isDefault = true, settings = ModeSettings(brightness = 80))
        val result = ModeResolver.resolve(listOf(default), setOf(1L), emptyMap())
        assertEquals(80, result.brightness)
        assertNull(result.darkMode)
    }

    @Test
    fun defaultMode_missingFromList_returnsEmptyBase() {
        val work = mode(1, 50, settings = ModeSettings(volumeMedia = 8))
        val result = ModeResolver.resolve(listOf(work), setOf(1L), emptyMap())
        assertEquals(8, result.volumeMedia)
    }

    @Test
    fun keyboardVibration_higherPriorityModeInSameGroupWins() {
        val low = mode(1, 10, settings = ModeSettings(keyboardVibrationIntensity = KeyboardVibration.OFF))
        val high = mode(2, 50, settings = ModeSettings(keyboardVibrationIntensity = KeyboardVibration.HIGH))
        val groups = mapOf(1L to listOf(100L), 2L to listOf(100L))
        val result = ModeResolver.resolve(listOf(low, high), setOf(1L, 2L), groups)
        assertEquals(KeyboardVibration.HIGH, result.keyboardVibrationIntensity)
    }

    @Test
    fun effectiveModes_excludesDefault() {
        val base = mode(1, 0, isDefault = true)
        val focus = mode(2, 10)
        val result = ModeResolver.effectiveModes(listOf(base, focus), setOf(1L, 2L), emptyMap())
        assertEquals(listOf(focus), result)
    }

    @Test
    fun effectiveModes_ungroupedActiveIncluded() {
        val a = mode(1, 10)
        val b = mode(2, 20)
        val result = ModeResolver.effectiveModes(listOf(a, b), setOf(1L, 2L), emptyMap())
        assertEquals(listOf(a, b), result)
    }

    @Test
    fun effectiveModes_groupLoserExcluded() {
        val home = mode(1, 10)
        val work = mode(2, 20)
        val groups = mapOf(1L to listOf(100L), 2L to listOf(100L))
        val result = ModeResolver.effectiveModes(listOf(home, work), setOf(1L, 2L), groups)
        assertEquals(listOf(work), result)
    }

    @Test
    fun effectiveModes_inactiveExcluded() {
        val a = mode(1, 10)
        val b = mode(2, 20)
        val result = ModeResolver.effectiveModes(listOf(a, b), setOf(2L), emptyMap())
        assertEquals(listOf(b), result)
    }

    @Test
    fun effectiveModes_emptyWhenNoneActive() {
        val result = ModeResolver.effectiveModes(listOf(mode(1, 10)), emptySet(), emptyMap())
        assertEquals(emptyList<Mode>(), result)
    }

    @Test
    fun mergeWith_unionsSuspendedApps_distinct() {
        val a = ModeSettings(suspendedApps = listOf("com.example.a", "com.example.b"))
        val b = ModeSettings(suspendedApps = listOf("com.example.b", "com.example.c"))
        val result = a.mergeWith(b)
        assertEquals(setOf("com.example.a", "com.example.b", "com.example.c"), result.suspendedApps?.toSet())
        assertEquals(listOf("com.example.a", "com.example.b", "com.example.c"), result.suspendedApps?.sorted())
    }

    @Test
    fun mergeWith_nullAndNull_staysNull() {
        val result = ModeSettings().mergeWith(ModeSettings())
        assertNull(result.suspendedApps)
    }

    @Test
    fun mergeWith_nullAndList_returnsList() {
        val result = ModeSettings().mergeWith(ModeSettings(suspendedApps = listOf("com.example.a")))
        assertEquals(listOf("com.example.a"), result.suspendedApps)
    }

    @Test
    fun mergeWith_isOrderIndependent() {
        val a = ModeSettings(suspendedApps = listOf("com.example.a", "com.example.b"))
        val b = ModeSettings(suspendedApps = listOf("com.example.b", "com.example.c"))
        assertEquals(a.mergeWith(b).suspendedApps?.toSet(), b.mergeWith(a).suspendedApps?.toSet())
    }

    @Test
    fun settingsFor_ignoresDefaultModeSuspendedApps() {
        val base = mode(1, 0, isDefault = true, settings = ModeSettings(suspendedApps = listOf("com.example.a")))
        val work = mode(2, 50, settings = ModeSettings(suspendedApps = listOf("com.example.b")))
        val result = ModeResolver.resolve(listOf(base, work), setOf(2L), emptyMap())
        assertEquals(setOf("com.example.b"), result.suspendedApps?.toSet())
    }

    @Test
    fun settingsFor_matchesResolve() {
        val base = mode(1, 0, isDefault = true, settings = ModeSettings(volumeMedia = 3))
        val home = mode(2, 10, settings = ModeSettings(volumeMedia = 5, darkMode = true))
        val work = mode(3, 20, settings = ModeSettings(volumeMedia = 8))
        val all = listOf(base, home, work)
        val groups = mapOf(2L to listOf(100L), 3L to listOf(100L))
        val active = setOf(2L, 3L)
        assertEquals(
            ModeResolver.resolve(all, active, groups),
            ModeResolver.settingsFor(all, ModeResolver.effectiveModes(all, active, groups)),
        )
    }
}
