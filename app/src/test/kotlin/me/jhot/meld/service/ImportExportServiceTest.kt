package me.jhot.meld.service

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import me.jhot.meld.data.db.dao.ExclusivityGroupDao
import me.jhot.meld.data.db.dao.ModeDao
import me.jhot.meld.data.model.Mode
import me.jhot.meld.data.model.ModeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ImportExportServiceTest {

    private val gson = Gson()
    private val fakeUri = mockk<Uri>()

    private fun serviceWithModes(modes: List<Mode> = emptyList()): ImportExportService {
        val modeDao = mockk<ModeDao> {
            every { getAll() } returns flowOf(modes)
        }
        val exclusivityGroupDao = mockk<ExclusivityGroupDao>(relaxed = true) {
            every { getAllCrossRefs() } returns flowOf(emptyList())
            every { getAllGroups() } returns flowOf(emptyList())
        }
        return ImportExportService(modeDao, exclusivityGroupDao, mockk(relaxed = true))
    }

    private fun serviceWithJson(existingModes: List<Mode> = emptyList(), json: String): ImportExportService {
        val inputStream = ByteArrayInputStream(json.toByteArray())
        val contentResolver = mockk<ContentResolver> {
            every { openInputStream(any()) } returns inputStream
        }
        val context = mockk<Context> {
            every { this@mockk.contentResolver } returns contentResolver
        }
        val modeDao = mockk<ModeDao> {
            every { getAll() } returns flowOf(existingModes)
        }
        val exclusivityGroupDao = mockk<ExclusivityGroupDao>(relaxed = true) {
            every { getAllCrossRefs() } returns flowOf(emptyList())
            every { getAllGroups() } returns flowOf(emptyList())
        }
        return ImportExportService(modeDao, exclusivityGroupDao, context)
    }

    @Test
    fun export_includesAllModes() = runTest {
        val modes = listOf(
            Mode(id = 1, name = "Default", isDefault = true, priority = 0),
            Mode(id = 2, name = "Work", priority = 50),
        )
        val json = serviceWithModes(modes).export()
        val parsed = gson.fromJson(json, Map::class.java)
        val modesList = parsed["modes"] as List<*>
        assertEquals(2, modesList.size)
    }

    @Test
    fun export_includesShowAsShortcut() = runTest {
        val modes = listOf(Mode(id = 1, name = "Work", priority = 50, showAsShortcut = true))
        val json = serviceWithModes(modes).export()
        val parsed = gson.fromJson(json, Map::class.java)
        val modesList = parsed["modes"] as List<Map<*, *>>
        assertEquals(true, modesList[0]["showAsShortcut"])
    }

    @Test
    fun export_omitsIdCreatedAtUpdatedAt() = runTest {
        val modes = listOf(
            Mode(id = 99, name = "Work", priority = 50, createdAt = 1000L, updatedAt = 2000L)
        )
        val json = serviceWithModes(modes).export()
        val parsed = gson.fromJson(json, Map::class.java)
        val modesList = parsed["modes"] as List<Map<*, *>>
        val modeMap = modesList[0]
        assertFalse("id must not be exported", modeMap.containsKey("id"))
        assertFalse("createdAt must not be exported", modeMap.containsKey("createdAt"))
        assertFalse("updatedAt must not be exported", modeMap.containsKey("updatedAt"))
    }

    @Test
    fun export_setsCurrentExportVersion() = runTest {
        val json = serviceWithModes().export()
        val parsed = gson.fromJson(json, Map::class.java)
        assertEquals(2.0, parsed["exportVersion"])
    }

    @Test
    fun export_onlyEmitsNonNullSettings() = runTest {
        val modes = listOf(
            Mode(name = "Work", priority = 50,
                settings = ModeSettings(brightness = 200))
        )
        val json = serviceWithModes(modes).export()
        val parsed = gson.fromJson(json, Map::class.java)
        val modesList = parsed["modes"] as List<Map<*, *>>
        val settings = modesList[0]["settings"] as Map<*, *>
        assertTrue("brightness should be present", settings.containsKey("brightness"))
        assertFalse("volumeMedia should be absent (null)", settings.containsKey("volumeMedia"))
    }

    @Test
    fun parseImport_returnsReady_whenNoConflicts() = runTest {
        val json = """{"exportVersion":1,"exportedAt":0,"modes":[{"name":"Work","type":"PRIMARY","priority":50,"settings":{}}]}"""
        val result = serviceWithJson(existingModes = emptyList(), json = json).parseImport(fakeUri)
        assertTrue(result is ImportResult.Ready)
        assertEquals("Work", (result as ImportResult.Ready).modes[0].name)
    }

    @Test
    fun parseImport_migratesLegacyKeyboardVibrationBackups() = runTest {
        val json = """{"exportVersion":2,"exportedAt":0,"modes":[
            {"name":"A","isDefault":false,"priority":1,"settings":{"keyboardVibration":true}},
            {"name":"B","isDefault":false,"priority":2,"settings":{"keyboardVibration":false}}]}"""
        val result = serviceWithJson(json = json).parseImport(fakeUri) as ImportResult.Ready
        assertEquals(me.jhot.meld.data.model.KeyboardVibration.MEDIUM, result.modes[0].settings.keyboardVibrationIntensity)
        assertEquals(me.jhot.meld.data.model.KeyboardVibration.OFF, result.modes[1].settings.keyboardVibrationIntensity)
    }

    @Test
    fun parseImport_returnsConflictsDetected_whenNameCollides() = runTest {
        val existing = listOf(Mode(id = 1, name = "Work", priority = 50))
        val json = """{"exportVersion":1,"exportedAt":0,"modes":[{"name":"Work","type":"PRIMARY","priority":70,"settings":{}}]}"""
        val result = serviceWithJson(existingModes = existing, json = json).parseImport(fakeUri)
        assertTrue(result is ImportResult.ConflictsDetected)
        assertEquals(listOf("Work"), (result as ImportResult.ConflictsDetected).conflictingNames)
    }

    @Test
    fun parseImport_conflictsResult_containsAllImportedModes() = runTest {
        val existing = listOf(Mode(id = 1, name = "Work", priority = 50))
        val json = """{"exportVersion":1,"exportedAt":0,"modes":[
            {"name":"Work","type":"PRIMARY","priority":70,"settings":{}},
            {"name":"Home","type":"SECONDARY","priority":30,"settings":{}}
        ]}"""
        val result = serviceWithJson(existingModes = existing, json = json).parseImport(fakeUri)
        assertTrue(result is ImportResult.ConflictsDetected)
        assertEquals(2, (result as ImportResult.ConflictsDetected).modes.size)
    }

    @Test
    fun parseImport_returnsMalformedJson_onInvalidJson() = runTest {
        val result = serviceWithJson(json = "not valid json { at all").parseImport(fakeUri)
        assertEquals(ImportResult.MalformedJson, result)
    }

    @Test
    fun parseImport_returnsMalformedJson_whenModesFieldAbsent() = runTest {
        val result = serviceWithJson(json = """{"exportVersion":1,"exportedAt":0}""").parseImport(fakeUri)
        assertEquals(ImportResult.MalformedJson, result)
    }

    @Test
    fun parseImport_returnsUnsupportedVersion_whenVersionTooHigh() = runTest {
        val json = """{"exportVersion":999,"exportedAt":0,"modes":[]}"""
        val result = serviceWithJson(json = json).parseImport(fakeUri)
        assertEquals(ImportResult.UnsupportedVersion, result)
    }

    @Test
    fun exportSingleMode_producesJsonWithExactlyOneMode() = runTest {
        val mode = Mode(id = 1, name = "Work", priority = 50)
        val json = serviceWithModes().exportSingleMode(mode)
        val parsed = gson.fromJson(json, Map::class.java)
        val modesList = parsed["modes"] as List<*>
        assertEquals(1, modesList.size)
    }

    @Test
    fun exportSingleMode_includesCorrectExportVersion() = runTest {
        val mode = Mode(name = "Work", priority = 50)
        val json = serviceWithModes().exportSingleMode(mode)
        val parsed = gson.fromJson(json, Map::class.java)
        assertEquals(
            ImportExportService.CURRENT_EXPORT_VERSION.toDouble(),
            parsed["exportVersion"]
        )
    }

    @Test
    fun exportSingleMode_includesShowAsShortcut() = runTest {
        val mode = Mode(id = 1, name = "Work", priority = 50, showAsShortcut = true)
        val json = serviceWithModes().exportSingleMode(mode)
        val parsed = gson.fromJson(json, Map::class.java)
        val modesList = parsed["modes"] as List<Map<*, *>>
        assertEquals(true, modesList[0]["showAsShortcut"])
    }

    @Test
    fun exportSingleMode_includesExportedAt() = runTest {
        val mode = Mode(name = "Work", priority = 50)
        val json = serviceWithModes().exportSingleMode(mode)
        val parsed = gson.fromJson(json, Map::class.java)
        assertTrue("exportedAt must be present", parsed.containsKey("exportedAt"))
        assertTrue("exportedAt must be positive", (parsed["exportedAt"] as Double) > 0)
    }

    @Test
    fun exportSingleMode_omitsIdCreatedAtUpdatedAt() = runTest {
        val mode = Mode(id = 99, name = "Work", priority = 50, createdAt = 1000L, updatedAt = 2000L)
        val json = serviceWithModes().exportSingleMode(mode)
        val parsed = gson.fromJson(json, Map::class.java)
        val modesList = parsed["modes"] as List<Map<*, *>>
        val modeMap = modesList[0]
        assertFalse("id must not be exported", modeMap.containsKey("id"))
        assertFalse("createdAt must not be exported", modeMap.containsKey("createdAt"))
        assertFalse("updatedAt must not be exported", modeMap.containsKey("updatedAt"))
    }

    @Test
    fun singleModeExportFileName_sanitizesSpacesToUnderscores() {
        val fileName = serviceWithModes().singleModeExportFileName("Work Mode")
        assertTrue("spaces must become underscores", fileName.contains("Work_Mode"))
    }

    @Test
    fun singleModeExportFileName_sanitizesSpecialCharacters() {
        val fileName = serviceWithModes().singleModeExportFileName("Night & Sleep")
        assertFalse("& must not appear in filename", fileName.contains("&"))
        assertFalse("space must not appear in filename", fileName.contains(" "))
        assertTrue("must start with meld-export-", fileName.startsWith("meld-export-"))
        assertTrue("must end with .json", fileName.endsWith(".json"))
    }
}
