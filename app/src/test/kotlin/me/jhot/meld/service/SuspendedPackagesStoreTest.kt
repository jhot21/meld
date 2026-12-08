package me.jhot.meld.service

import android.content.SharedPreferences
import io.mockk.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class SuspendedPackagesStoreTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var editor: SharedPreferences.Editor
    private lateinit var store: SuspendedPackagesStore

    @Before
    fun setup() {
        prefs = mockk()
        editor = mockk()
        every { prefs.edit() } returns editor
        every { editor.putStringSet(any(), any()) } returns editor
        every { editor.commit() } returns true
        store = SuspendedPackagesStore(prefs)
    }

    @Test
    fun all_returnsEmpty_whenUnset() {
        // Real SharedPreferences returns an empty set for an unset key, not null.
        every { prefs.getStringSet("suspended_packages", any()) } returns emptySet()

        assertTrue(store.all().isEmpty())
    }

    @Test
    fun addAll_mergesWithExisting_andCommits() {
        val existing = mutableSetOf("com.example.a")
        every { prefs.getStringSet("suspended_packages", any()) } returns existing

        assertTrue(store.addAll(listOf("com.example.b")))

        val stored = slot<MutableSet<String>>()
        verify { editor.putStringSet("suspended_packages", capture(stored)) }
        assertEquals(setOf("com.example.a", "com.example.b"), stored.captured)
        // Android forbids mutating the set returned by getStringSet(), so a copy must be stored.
        assertNotSame(existing, stored.captured)
        verify { editor.commit() }
        verify(exactly = 0) { editor.apply() }
    }

    @Test
    fun removeAll_removesOnly_requested() {
        every { prefs.getStringSet("suspended_packages", any()) } returns setOf("com.example.a", "com.example.b")

        assertTrue(store.removeAll(listOf("com.example.a")))

        val stored = slot<MutableSet<String>>()
        verify { editor.putStringSet("suspended_packages", capture(stored)) }
        assertEquals(setOf("com.example.b"), stored.captured)
        verify { editor.commit() }
        verify(exactly = 0) { editor.apply() }
    }

    @Test
    fun all_returnsDefensiveCopy() {
        val stored = mutableSetOf("com.example.a")
        every { prefs.getStringSet("suspended_packages", any()) } returns stored

        val snapshot = store.all()
        stored.add("com.example.b")

        assertEquals(setOf("com.example.a"), snapshot)
    }

    @Test
    fun addAll_returnsFalse_whenCommitFails() {
        every { prefs.getStringSet("suspended_packages", any()) } returns null
        every { editor.commit() } returns false

        assertFalse(store.addAll(listOf("com.example.a")))
    }

    @Test
    fun removeAll_returnsFalse_whenCommitFails() {
        every { prefs.getStringSet("suspended_packages", any()) } returns null
        every { editor.commit() } returns false

        assertFalse(store.removeAll(listOf("com.example.a")))
    }
}
