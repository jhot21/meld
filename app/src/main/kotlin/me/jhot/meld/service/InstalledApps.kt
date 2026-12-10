package me.jhot.meld.service

import android.content.Context
import android.content.Intent

/** One row in the block-apps picker. [installed] is false for stored names no longer on the device. */
data class AppEntry(
    val packageName: String,
    val label: String,
    val installed: Boolean,
)

/** Supplies the launchable apps shown in the mode editor's block-apps picker. */
fun interface InstalledAppsSource {
    fun launchableApps(): List<AppEntry>
}

/** Lists apps with a launcher activity. Requires QUERY_ALL_PACKAGES on targetSdk 30+. */
class AndroidInstalledApps(private val context: Context) : InstalledAppsSource {

    override fun launchableApps(): List<AppEntry> {
        val packageManager = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(intent, 0)
            .mapNotNull { it.activityInfo?.applicationInfo }
            .distinctBy { it.packageName }
            .map { info ->
                AppEntry(
                    packageName = info.packageName,
                    label = info.loadLabel(packageManager).toString(),
                    installed = true,
                )
            }
    }
}

/**
 * Builds the picker list: launchable apps minus the deny-list, plus selected package names that
 * are not installed (so they can be removed), filtered by [query]. Selected apps sort first, each group by label.
 * Selected packages that are denied are dropped: they can never be blocked.
 * Callers pass the selection as it was when the picker opened, so rows don't jump while ticking.
 */
fun buildPickerEntries(
    installed: List<AppEntry>,
    selected: List<String>,
    denied: Set<String>,
    query: String,
): List<AppEntry> {
    val installedPackages = installed.mapTo(HashSet()) { it.packageName }
    val selectedPackages = selected.toHashSet()
    val visible = installed.filterNot { it.packageName in denied }
    val missing = selected
        .filterNot { it in installedPackages || it in denied }
        .distinct()
        .map { AppEntry(packageName = it, label = it, installed = false) }

    return (visible + missing)
        .filter {
            query.isBlank() ||
                it.label.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
        .sortedWith(
            compareBy<AppEntry> { it.packageName !in selectedPackages }
                .thenBy(String.CASE_INSENSITIVE_ORDER, AppEntry::label)
                .thenBy(AppEntry::packageName),
        )
}
