package me.jhot.meld.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageNamesTest {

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
