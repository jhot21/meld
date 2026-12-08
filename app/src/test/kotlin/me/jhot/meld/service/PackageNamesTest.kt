package me.jhot.meld.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageNamesTest {

    @Test
    fun planChunks_emptyListIsEmptyPlan() {
        assertEquals(emptyList<List<String>>(), PackageNames.planChunks(emptyList(), 50))
    }

    @Test
    fun planChunks_exactlyFiftyIsOneChunk() {
        val packages = (1..50).map { "com.example.app$it" }

        assertEquals(listOf(packages), PackageNames.planChunks(packages, 50))
    }

    @Test
    fun planChunks_fiftyOneIsTwoChunks() {
        val packages = (1..51).map { "com.example.app$it" }

        val plan = PackageNames.planChunks(packages, 50)

        assertEquals(listOf(50, 1), plan.map { it.size })
        assertEquals(packages, plan.flatten())
    }

    @Test
    fun planChunks_rejectsWholeCallOnAnyInvalidName() {
        val invalid = listOf("com.example.one", "-rf", "com.example.two")

        assertFalse(runCatching { PackageNames.planChunks(invalid, 50) }.isSuccess)
    }

    @Test
    fun isValid_acceptsOrdinaryPackageNames() {
        assertTrue(PackageNames.isValid("com.example.app"))
        assertTrue(PackageNames.isValid("a_b.c1"))
    }

    @Test
    fun isValid_rejectsEmptyAndShellMetacharacters() {
        for (name in listOf("", "-rf", "a b", "a;b", "a\$b", "a/b", "../x")) {
            assertFalse("expected \"$name\" to be rejected", PackageNames.isValid(name))
        }
    }

    @Test
    fun parseConfirmed_returnsPackagesInRequestedState() {
        val output = """
            Package com.example.a new suspended state: true
            Package com.example.b new suspended state: false
            Package com.example.c new suspended state: true
            Error: java.lang.IllegalArgumentException
        """.trimIndent()

        assertEquals(
            setOf("com.example.a", "com.example.c"),
            PackageNames.parseConfirmed(output, suspended = true),
        )
        assertEquals(
            setOf("com.example.b"),
            PackageNames.parseConfirmed(output, suspended = false),
        )
    }
}
