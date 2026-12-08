package me.jhot.meld.service

/** Suspends packages through the Shizuku UserService; null means the outcome is uncertain. */
class ShizukuPackageSuspender : PackageSuspender {

    override suspend fun suspend(packages: List<String>): Set<String>? =
        ShizukuGranter.suspendPackages(packages)

    override suspend fun unsuspend(packages: List<String>): Set<String>? =
        ShizukuGranter.unsuspendPackages(packages)
}
