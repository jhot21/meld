package me.jhot.meld.service

import android.content.Context
import android.content.pm.PackageManager

/** Reads installation and suspension state from the real [PackageManager]. */
class AndroidPackageState(private val context: Context) : PackageState {

    override fun isInstalled(pkg: String): Boolean = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    override fun isSuspended(pkg: String): Boolean = try {
        context.packageManager.isPackageSuspended(pkg)
    } catch (e: PackageManager.NameNotFoundException) {
        false
    } catch (e: IllegalArgumentException) {
        false
    }
}
