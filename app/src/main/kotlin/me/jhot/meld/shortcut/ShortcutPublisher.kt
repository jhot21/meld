package me.jhot.meld.shortcut

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.jhot.meld.data.model.Mode

interface ShortcutGateway {
    val cap: Int

    /** Dynamic and pinned shortcut ids owned by Meld ("mode-" only). */
    fun existingIds(): Set<String>

    /** Replaces the dynamic shortcuts; list order is the rank. */
    fun setDynamic(modes: List<Mode>): Boolean

    fun update(modes: List<Mode>): Boolean

    fun disable(ids: List<String>, message: String)
}

/**
 * Reconciles the launcher's dynamic shortcuts with the opted-in modes.
 *
 * Only shortcut-relevant fields are observed, so changing a mode's settings does not republish.
 * A failed publish is logged and the next emission retries.
 */
class ShortcutPublisher(
    private val modes: Flow<List<Mode>>,
    private val gateway: () -> ShortcutGateway,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val refreshCount = MutableStateFlow(0L)
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch(dispatcher) {
            modes
                .map { list -> list.map { it.toSnapshot() } }
                .distinctUntilChanged()
                .combine(refreshCount) { snapshots, _ -> snapshots }
                .conflate()
                // A database that fails to open must not take the process down from here.
                .catch { e -> Log.w(TAG, "Reading modes failed; will retry on refresh", e) }
                .collect { snapshots -> publish(snapshots) }
        }
    }

    /** Republishes the current modes, for example when Meld returns to the foreground. */
    fun refresh() {
        val current = job ?: return
        if (current.isActive) refreshCount.update { it + 1 } else start()
    }

    private fun publish(snapshots: List<ModeSnapshot>) {
        try {
            val gateway = gateway()
            val plan = planShortcuts(
                modes = snapshots.map { it.toMode() },
                existingIds = gateway.existingIds(),
                cap = gateway.cap,
            )
            logIfFalse(gateway.setDynamic(plan.dynamic), "setDynamicShortcuts")
            if (plan.update.isNotEmpty()) {
                logIfFalse(gateway.update(plan.update), "updateShortcuts")
            }
            if (plan.disable.isNotEmpty()) {
                gateway.disable(plan.disable, MODE_DELETED_MESSAGE)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Shortcut publish failed", e)
        }
    }

    private fun logIfFalse(success: Boolean, api: String) {
        if (!success) Log.w(TAG, "$api returned false; will retry on the next change")
    }

    private data class ModeSnapshot(
        val id: Long,
        val name: String,
        val priority: Int,
        val isDefault: Boolean,
        val showAsShortcut: Boolean,
    ) {
        fun toMode() = Mode(
            id = id,
            name = name,
            isDefault = isDefault,
            priority = priority,
            showAsShortcut = showAsShortcut,
        )
    }

    private fun Mode.toSnapshot() = ModeSnapshot(
        id = id,
        name = name,
        priority = priority,
        isDefault = isDefault,
        showAsShortcut = showAsShortcut,
    )

    private companion object {
        const val TAG = "ShortcutPublisher"
        const val MODE_DELETED_MESSAGE = "Mode deleted"
    }
}
