package me.jhot.meld.service

import android.content.SharedPreferences

/**
 * Records the packages Meld has actually suspended, so they can be unsuspended later.
 *
 * Lives in device-protected storage: the record must survive and be readable before the user
 * unlocks, and it is meaningless on another device, so Auto Backup excludes it.
 */
class SuspendedPackagesStore(private val prefs: SharedPreferences) {

    fun all(): Set<String> = prefs.getStringSet(KEY, emptySet()).orEmpty().toSet()

    /** Returns the commit() result; false means the record was not persisted. */
    @Synchronized
    fun addAll(packages: Collection<String>): Boolean {
        val merged = all().toMutableSet()
        merged.addAll(packages)
        return prefs.edit().putStringSet(KEY, merged).commit()
    }

    /** Returns the commit() result; false means the record was not persisted. */
    @Synchronized
    fun removeAll(packages: Collection<String>): Boolean {
        val remaining = all().toMutableSet()
        remaining.removeAll(packages)
        return prefs.edit().putStringSet(KEY, remaining).commit()
    }

    companion object {
        private const val KEY = "suspended_packages"
    }
}
