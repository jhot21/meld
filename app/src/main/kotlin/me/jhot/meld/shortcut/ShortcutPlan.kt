package me.jhot.meld.shortcut

import me.jhot.meld.data.model.Mode

/** Action for a shortcut tap; handled by ShortcutToggleActivity. */
const val ACTION_TOGGLE_MODE = "me.jhot.meld.action.TOGGLE_MODE"

/** Long extra carrying the mode id for [ACTION_TOGGLE_MODE]. */
const val EXTRA_MODE_ID = "modeId"

/** Explicit component that handles [ACTION_TOGGLE_MODE]. */
const val SHORTCUT_TOGGLE_ACTIVITY = "me.jhot.meld.shortcut.ShortcutToggleActivity"

internal const val SHORTCUT_ID_PREFIX = "mode-"

fun shortcutId(modeId: Long): String = "$SHORTCUT_ID_PREFIX$modeId"

/**
 * Shortcuts to write on each publish:
 * - [dynamic]: the capped selection, in display order.
 * - [update]: existing shortcuts that are no longer dynamic but whose mode still exists
 *   (deselected, over cap, or pinned), so their labels follow renames.
 * - [disable]: existing shortcut ids whose mode is gone.
 */
data class ShortcutPlan(
    val dynamic: List<Mode>,
    val update: List<Mode>,
    val disable: List<String>,
)

/** Whether this mode takes a shortcut slot; the menu's cap and the publisher must agree. */
val Mode.wantsShortcut: Boolean get() = showAsShortcut && !isDefault && name.isNotBlank()

fun planShortcuts(modes: List<Mode>, existingIds: Set<String>, cap: Int): ShortcutPlan {
    val order = compareByDescending<Mode> { it.priority }.thenBy { it.name }
    val dynamic = modes
        .filter { it.wantsShortcut }
        .sortedWith(order)
        .take(cap.coerceAtLeast(0))

    val dynamicIds = dynamic.mapTo(mutableSetOf()) { shortcutId(it.id) }
    val modesById = modes.associateBy { shortcutId(it.id) }

    val update = mutableListOf<Mode>()
    val disable = mutableListOf<String>()
    for (existingId in existingIds) {
        if (existingId in dynamicIds) continue
        val mode = modesById[existingId]
        if (mode != null) update.add(mode) else disable.add(existingId)
    }

    return ShortcutPlan(
        dynamic = dynamic,
        update = update.sortedWith(order),
        disable = disable.sorted(),
    )
}
