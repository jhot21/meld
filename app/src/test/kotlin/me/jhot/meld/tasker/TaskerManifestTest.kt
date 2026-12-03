package me.jhot.meld.tasker

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Tasker picks the State or Event category purely from the config activity's intent action. */
class TaskerManifestTest {

    private fun actionsOf(activity: String): List<String> {
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml"))
        val activities = manifest.getElementsByTagName("activity")
        val element = (0 until activities.length).map { activities.item(it) as Element }
            .single { it.getAttribute("android:name") == ".tasker.$activity" }
        val actions = element.getElementsByTagName("action")
        return (0 until actions.length).map { (actions.item(it) as Element).getAttribute("android:name") }
    }

    private val editEvent = listOf("net.dinglisch.android.tasker.ACTION_EDIT_EVENT")

    @Test
    fun modeActivated_isRegisteredAsEvent() {
        assertEquals(editEvent, actionsOf("ModeActivatedActivity"))
    }

    @Test
    fun modeDeactivated_isRegisteredAsEvent() {
        assertEquals(editEvent, actionsOf("ModeDeactivatedActivity"))
    }

    @Test
    fun modeState_isRegisteredAsState() {
        assertEquals(listOf("com.twofortyfouram.locale.intent.action.EDIT_CONDITION"), actionsOf("ModeStateActivity"))
    }
}
