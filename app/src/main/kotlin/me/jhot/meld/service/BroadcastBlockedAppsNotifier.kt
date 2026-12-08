package me.jhot.meld.service

import android.content.Intent
import android.util.Log

/**
 * Sends [ACTION] as an implicit broadcast guarded by [PERMISSION], so only runtime-registered
 * receivers in apps the user has granted that permission to hear it. Sent after a suspend/unsuspend
 * pass changes the recorded set, never on a mode change; clients treat it as a nudge and re-query
 * the provider.
 */
class BroadcastBlockedAppsNotifier(
    private val isSharingEnabled: () -> Boolean,
    private val send: (Intent, String) -> Unit,
) : BlockedAppsNotifier {

    override fun onChanged(packages: Set<String>) {
        if (!isSharingEnabled()) return
        val intent = Intent(ACTION)
        intent.putExtra(EXTRA_PACKAGES, packages.sorted().toTypedArray())
        Log.d(TAG, "send $ACTION packages=$packages")
        send(intent, PERMISSION)
    }

    companion object {
        const val ACTION = "meld.intent.BLOCKED_APPS_CHANGED"
        const val EXTRA_PACKAGES = "packages"
        const val PERMISSION = BroadcastModesChangedNotifier.PERMISSION
        private const val TAG = "MeldNotifier"
    }
}
