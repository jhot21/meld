package me.jhot.meld.service

/** Receives the packages Meld has actually suspended, after each reconciliation pass. */
fun interface BlockedAppsNotifier {
    fun onChanged(packages: Set<String>)
}
