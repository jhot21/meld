package me.jhot.meld.service

import org.junit.Assert.assertEquals
import org.junit.Test

class InstalledAppsTest {

    private fun entry(packageName: String, label: String) =
        AppEntry(packageName = packageName, label = label, installed = true)

    @Test
    fun buildPickerEntries_hidesDenied() {
        val entries = buildPickerEntries(
            installed = listOf(
                entry("com.example.allowed", "Allowed"),
                entry("com.example.denied", "Denied"),
            ),
            selected = emptyList(),
            denied = setOf("com.example.denied"),
            query = "",
        )

        assertEquals(listOf(entry("com.example.allowed", "Allowed")), entries)
    }

    @Test
    fun buildPickerEntries_appendsSelectedButUninstalledAsNotInstalled() {
        val entries = buildPickerEntries(
            installed = listOf(entry("com.example.allowed", "Allowed")),
            selected = listOf("com.example.gone"),
            denied = emptySet(),
            query = "",
        )

        assertEquals(
            listOf(
                entry("com.example.allowed", "Allowed"),
                AppEntry(packageName = "com.example.gone", label = "com.example.gone", installed = false),
            ),
            entries,
        )
    }

    @Test
    fun buildPickerEntries_filtersByLabelCaseInsensitive() {
        val entries = buildPickerEntries(
            installed = listOf(
                entry("com.example.camera", "Camera"),
                entry("com.example.mail", "Mail"),
            ),
            selected = emptyList(),
            denied = emptySet(),
            query = "cam",
        )

        assertEquals(listOf(entry("com.example.camera", "Camera")), entries)
    }

    @Test
    fun buildPickerEntries_sortsByLabel() {
        val entries = buildPickerEntries(
            installed = listOf(
                entry("com.example.b", "bravo"),
                entry("com.example.a", "Alpha"),
            ),
            selected = emptyList(),
            denied = emptySet(),
            query = "",
        )

        assertEquals(listOf("Alpha", "bravo"), entries.map { it.label })
    }

    @Test
    fun buildPickerEntries_dropsSelectedThatAreDenied() {
        val entries = buildPickerEntries(
            installed = emptyList(),
            selected = listOf("com.example.denied", "com.example.kept"),
            denied = setOf("com.example.denied"),
            query = "",
        )

        assertEquals(
            listOf(AppEntry(packageName = "com.example.kept", label = "com.example.kept", installed = false)),
            entries,
        )
    }
}
