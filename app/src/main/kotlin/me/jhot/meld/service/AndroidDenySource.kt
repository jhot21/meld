package me.jhot.meld.service

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.telecom.TelecomManager
import android.util.Log
import android.view.inputmethod.InputMethodManager

private const val TAG = "AndroidDenySource"

/** Resolves the packages that can take over the phone if they were suspended. */
class AndroidDenySource(private val context: Context) : DenySource {

    override fun protectedPackages(): Set<String>? = try {
        resolve()
    } catch (e: Exception) {
        Log.w(TAG, "Deny-list resolution failed; blocking disabled", e)
        null
    }

    private fun resolve(): Set<String>? {
        val packageManager = context.packageManager

        val homePackages = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            0,
        ).mapNotNull { it.activityInfo?.packageName }.toSet()
        // Without a home handler the device may be unusable; refuse to guess.
        if (homePackages.isEmpty()) {
            Log.w(TAG, "No HOME handler found; blocking disabled")
            return null
        }

        val inputMethodManager =
            context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val inputMethods = inputMethodManager.inputMethodList.map { it.packageName }
        val defaultInputMethod =
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore('/')
                ?.takeIf { it.isNotEmpty() }

        val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        val dialerPackages = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_DIAL),
            0,
        ).mapNotNull { it.activityInfo?.packageName }

        return homePackages +
            inputMethods +
            listOfNotNull(defaultInputMethod) +
            listOfNotNull(telecomManager.defaultDialerPackage) +
            dialerPackages +
            setOf("com.android.server.telecom", "com.android.phone")
    }
}
