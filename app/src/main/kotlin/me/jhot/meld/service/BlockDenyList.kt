package me.jhot.meld.service

/** Supplies the packages Meld must never block, or null when they cannot be resolved. */
interface DenySource {
    fun protectedPackages(): Set<String>?
}

/**
 * Filters requested packages against the apps that must never be suspended.
 *
 * The fixed names are a floor, not a guarantee: a ROM may use different packages for
 * the launcher, dialer or IME, so those are resolved by [DenySource]. If the source
 * cannot resolve them the whole list is treated as unresolvable and nothing may be blocked.
 */
class BlockDenyList(
    private val source: DenySource,
    private val fixed: Set<String> = FIXED,
) {

    /** null when the source cannot resolve; otherwise [requested] minus every protected package. */
    fun filter(requested: Collection<String>): Set<String>? {
        val protected = protectedSet() ?: return null
        return requested.filterNot { it in protected }.toSet()
    }

    /** For the picker: packages that must not be offered. Same null semantics. */
    fun protectedSet(): Set<String>? {
        val resolved = source.protectedPackages() ?: return null
        return fixed + resolved
    }

    companion object {
        val FIXED: Set<String> = setOf(
            "me.jhot.meld",
            "moe.shizuku.privileged.api",
            "net.dinglisch.android.taskerm",
            "com.android.settings",
            "com.android.systemui",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
        )
    }
}
