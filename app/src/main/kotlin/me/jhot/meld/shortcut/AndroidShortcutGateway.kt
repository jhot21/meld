package me.jhot.meld.shortcut

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import me.jhot.meld.MainActivity
import me.jhot.meld.R
import me.jhot.meld.data.model.Mode

/** Publishes shortcuts through the framework [ShortcutManager]. */
class AndroidShortcutGateway(private val context: Context) : ShortcutGateway {

    private val shortcutManager = context.getSystemService(ShortcutManager::class.java)!!

    override val cap: Int
        get() = shortcutManager.maxShortcutCountPerActivity

    override fun existingIds(): Set<String> =
        shortcutManager
            .getShortcuts(ShortcutManager.FLAG_MATCH_DYNAMIC or ShortcutManager.FLAG_MATCH_PINNED)
            .map { it.id }
            .filterTo(mutableSetOf()) { it.startsWith(SHORTCUT_ID_PREFIX) }

    override fun setDynamic(modes: List<Mode>): Boolean =
        shortcutManager.setDynamicShortcuts(modes.mapIndexed { index, mode -> mode.toShortcutInfo(index) })

    override fun update(modes: List<Mode>): Boolean =
        shortcutManager.updateShortcuts(modes.map { it.toShortcutInfo() })

    override fun disable(ids: List<String>, message: String) {
        shortcutManager.disableShortcuts(ids, message)
    }

    private fun Mode.toShortcutInfo(rank: Int? = null): ShortcutInfo {
        val toggleIntent = Intent(ACTION_TOGGLE_MODE)
            .setComponent(ComponentName(context, SHORTCUT_TOGGLE_ACTIVITY))
            .putExtra(EXTRA_MODE_ID, id)
        return ShortcutInfo.Builder(context, shortcutId(id))
            .setShortLabel(name)
            .setLongLabel(name)
            .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_toggle))
            .setIntent(toggleIntent)
            .setActivity(ComponentName(context, MainActivity::class.java))
            .apply { if (rank != null) setRank(rank) }
            .build()
    }
}
