package me.jhot.meld.shortcut

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.jhot.meld.MeldApplication
import me.jhot.meld.service.ToggleResult

/** Toast text for a shortcut toggle; [result] is null when the mode no longer exists. */
fun toggleMessage(result: ToggleResult?): String = when {
    result == null -> "Mode no longer exists"
    result.active -> "${result.name} activated"
    else -> "${result.name} deactivated"
}

/** Headless entry point for a [ACTION_TOGGLE_MODE] shortcut tap. */
class ShortcutToggleActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MeldApplication
        val modeId = intent?.takeIf { it.action == ACTION_TOGGLE_MODE }
            ?.getLongExtra(EXTRA_MODE_ID, -1L)
            ?: -1L
        finish()

        app.applicationScope.launch {
            val message = try {
                toggleMessage(app.modeRepository.toggleMode(modeId))
            } catch (e: Exception) {
                Log.w(TAG, "Failed to toggle mode $modeId", e)
                "Couldn't toggle mode"
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private companion object {
        const val TAG = "ShortcutToggle"
    }
}
