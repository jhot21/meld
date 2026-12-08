package me.jhot.meld.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlockDenyListTest {

    private class FakeDenySource(private val packages: Set<String>?) : DenySource {
        override fun protectedPackages(): Set<String>? = packages
    }

    private fun denyList(source: DenySource = FakeDenySource(emptySet())) =
        BlockDenyList(source)

    @Test
    fun filter_removesFixedPackages() {
        val result = denyList().filter(
            listOf(
                "me.jhot.meld",
                "moe.shizuku.privileged.api",
                "net.dinglisch.android.taskerm",
                "com.android.settings",
                "com.android.systemui",
                "com.google.android.packageinstaller",
                "com.android.packageinstaller",
                "com.google.android.permissioncontroller",
                "com.android.permissioncontroller",
                "com.example.ordinary",
            ),
        )

        assertEquals(setOf("com.example.ordinary"), result)
    }

    @Test
    fun filter_removesSourceProtectedPackages() {
        val result = denyList(FakeDenySource(setOf("com.example.launcher")))
            .filter(listOf("com.example.launcher", "com.example.ordinary"))

        assertEquals(setOf("com.example.ordinary"), result)
    }

    @Test
    fun filter_returnsNull_whenSourceUnresolvable() {
        assertNull(denyList(FakeDenySource(null)).filter(listOf("com.example.ordinary")))
        assertNull(denyList(FakeDenySource(null)).protectedSet())
    }

    @Test
    fun protectedSet_isFixedUnionSource() {
        val result = denyList(FakeDenySource(setOf("com.example.launcher"))).protectedSet()

        assertEquals(BlockDenyList.FIXED + "com.example.launcher", result)
    }

    @Test
    fun filter_keepsOrdinaryApps() {
        val requested = listOf("com.example.one", "com.example.two")

        assertEquals(requested.toSet(), denyList().filter(requested))
    }

    @Test
    fun filter_dedupes() {
        val result = denyList().filter(
            listOf("com.example.ordinary", "com.example.ordinary", "com.example.other"),
        )

        assertEquals(setOf("com.example.ordinary", "com.example.other"), result)
    }

    @Test
    fun filter_emptyRequested_returnsEmptySet() {
        assertEquals(emptySet<String>(), denyList().filter(emptyList()))
    }
}
