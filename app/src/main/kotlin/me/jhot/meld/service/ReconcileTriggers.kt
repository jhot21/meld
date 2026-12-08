package me.jhot.meld.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.telecom.TelecomManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

/**
 * Debounces and coalesces the events that require a suspension reconciliation pass.
 *
 * All triggers pass through one conflated channel, so a burst collapses into at most one
 * extra pass. A pass requested before the user is unlocked (meld.db is unreadable then) is
 * skipped; [onUnlocked] always triggers, so the unlock itself runs a pass.
 */
class ReconcileTriggers(
    private val reconcile: suspend () -> Unit,
    private val scope: CoroutineScope,
    private val isUnlocked: () -> Boolean,
    private val debounceMs: Long = 500,
    private val retryDelayMs: Long = 10_000,
    private val maxRetries: Int = 3,
) {
    private val channel = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (ignored in channel) {
                // Restart the quiet window for every trigger that arrives mid-debounce.
                while (true) {
                    delay(debounceMs)
                    if (!channel.tryReceive().isSuccess) break
                }
                if (!isUnlocked()) continue
                var failures = 0
                while (true) {
                    try {
                        reconcile()
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Reconciliation pass failed", e)
                        failures++
                        if (failures > maxRetries) break
                        delay(retryDelayMs)
                    }
                }
            }
        }
    }

    fun onTrigger() {
        channel.trySend(Unit)
    }

    fun onUnlocked() {
        onTrigger()
    }

    /** Registers the runtime receivers and Shizuku listeners. Untested Android glue. */
    fun start(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val action = intent.action ?: return
                if (action == Intent.ACTION_USER_UNLOCKED) {
                    onUnlocked()
                    return
                }
                val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                if (shouldReconcileFor(action, replacing)) {
                    onTrigger()
                }
            }
        }
        val packageFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        val otherFilter = IntentFilter().apply {
            addAction(Intent.ACTION_INPUT_METHOD_CHANGED)
            addAction(TelecomManager.ACTION_DEFAULT_DIALER_CHANGED)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_USER_UNLOCKED)
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            packageFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        ContextCompat.registerReceiver(
            context,
            receiver,
            otherFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        Shizuku.addBinderReceivedListenerSticky { onTrigger() }
        Shizuku.addRequestPermissionResultListener { _, _ -> onTrigger() }
    }

    private companion object {
        const val TAG = "ReconcileTriggers"
    }
}

fun shouldReconcileFor(action: String, replacing: Boolean): Boolean = when (action) {
    Intent.ACTION_PACKAGE_ADDED,
    Intent.ACTION_PACKAGE_CHANGED,
    Intent.ACTION_INPUT_METHOD_CHANGED,
    TelecomManager.ACTION_DEFAULT_DIALER_CHANGED,
    Intent.ACTION_USER_PRESENT,
    -> true

    Intent.ACTION_PACKAGE_REMOVED -> !replacing

    else -> false
}

/** Runs [trigger] after [clear] finishes, including when [clear] fails. */
suspend fun clearThenTrigger(clear: suspend () -> Unit, trigger: () -> Unit) {
    try {
        clear()
    } finally {
        trigger()
    }
}
