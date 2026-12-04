package me.jhot.meld.shortcut

import me.jhot.meld.data.model.Mode
import me.jhot.meld.data.model.ModeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutPlanTest {

    private fun mode(
        id: Long,
        name: String,
        priority: Int = 0,
        isDefault: Boolean = false,
        showAsShortcut: Boolean = true,
    ) = Mode(
        id = id,
        name = name,
        isDefault = isDefault,
        priority = priority,
        settings = ModeSettings(),
        showAsShortcut = showAsShortcut,
    )

    @Test
    fun planShortcuts_onlyOptedInNonDefaultNamedModes() {
        val plan = planShortcuts(
            modes = listOf(
                mode(1, "Opted in"),
                mode(2, "Not opted in", showAsShortcut = false),
                mode(3, "Default", isDefault = true, showAsShortcut = true),
                mode(4, "   ", showAsShortcut = true),
            ),
            existingIds = emptySet(),
            cap = 15,
        )

        assertEquals(listOf(1L), plan.dynamic.map { it.id })
    }

    @Test
    fun planShortcuts_ordersByPriorityThenNameAndTruncatesToCap() {
        val plan = planShortcuts(
            modes = listOf(
                mode(1, "Zulu", priority = 20),
                mode(2, "Mid", priority = 10),
                mode(3, "Alpha", priority = 20),
            ),
            existingIds = emptySet(),
            cap = 2,
        )

        assertEquals(listOf(3L, 1L), plan.dynamic.map { it.id })
    }

    @Test
    fun planShortcuts_keepsStableIdAndNewNameOnRename() {
        val before = planShortcuts(
            modes = listOf(mode(5, "Focus")),
            existingIds = setOf("mode-5"),
            cap = 15,
        )
        val after = planShortcuts(
            modes = listOf(mode(5, "Deep Work")),
            existingIds = setOf("mode-5"),
            cap = 15,
        )

        assertEquals("mode-5", shortcutId(5))
        assertEquals(5L, before.dynamic.single().id)
        assertEquals("mode-5", shortcutId(before.dynamic.single().id))
        assertEquals("Deep Work", after.dynamic.single().name)
        assertTrue(after.update.isEmpty())
        assertTrue(after.disable.isEmpty())
    }

    @Test
    fun planShortcuts_existingDeselectedOrOverCapIdsGoToUpdate() {
        val plan = planShortcuts(
            modes = listOf(
                mode(1, "Selected", priority = 30),
                mode(2, "Deselected", priority = 20, showAsShortcut = false),
                mode(3, "Over cap", priority = 10),
            ),
            existingIds = setOf("mode-1", "mode-2", "mode-3"),
            cap = 1,
        )

        assertEquals(listOf(1L), plan.dynamic.map { it.id })
        assertEquals(listOf(2L, 3L), plan.update.map { it.id })
        assertTrue(plan.disable.isEmpty())
    }

    @Test
    fun planShortcuts_existingIdWithNoModeGoesToDisable() {
        val plan = planShortcuts(
            modes = listOf(mode(1, "Focus")),
            existingIds = setOf("mode-1", "mode-9"),
            cap = 15,
        )

        assertEquals(listOf("mode-9"), plan.disable)
        assertTrue(plan.update.isEmpty())
    }
}
