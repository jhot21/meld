package me.jhot.meld.service

import android.content.Context
import android.media.AudioManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.jhot.meld.data.model.ModeSettings
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsApplierHeadphoneTest {

    private val am = mockk<AudioManager>(relaxed = true) {
        // Old level before the set, target reached after it, so the Shizuku fallback stays out.
        every { getStreamVolume(AudioManager.STREAM_MUSIC) } returnsMany listOf(5, 25)
    }
    private val context = mockk<Context>(relaxed = true) {
        every { getSystemService(Context.AUDIO_SERVICE) } returns am
    }
    private val checker = mockk<PermissionChecker>(relaxed = true) {
        every { canWriteSettings() } returns true
    }
    private val session = mockk<OverrideSessionStore>(relaxed = true)

    private fun TestScope.applier() = SettingsApplier(
        context = context,
        permissionChecker = checker,
        overrideSessionStore = session,
        applicationScope = backgroundScope,
        reconciler = mockk(relaxed = true),
        hasShizuku = { false },
        recordedPackages = { emptySet() },
        onBlockedChanged = {},
        scheduleRetry = {},
        soundDoseKeeper = mockk(relaxed = true),
    )

    private val on = ModeSettings(volumeMedia = 25, reapplyVolumeOnHeadphones = true)

    private fun verifyUntouched() = verify(exactly = 0) { am.setStreamVolume(any(), any(), any()) }

    @Test
    fun on_setsVolume() = runTest {
        applier().reapplyHeadphoneVolume(on)

        verify { am.setStreamVolume(AudioManager.STREAM_MUSIC, 25, 0) }
    }

    @Test
    fun cappedVolume_fallsBackToWiredOutputsOnly() = runTest {
        mockkObject(ShizukuGranter)
        try {
            every { am.getStreamVolume(AudioManager.STREAM_MUSIC) } returns 5
            every { ShizukuGranter.hasPermission() } returns true
            coEvery { ShizukuGranter.setMediaVolumeDirect(any()) } returns true
            coEvery { ShizukuGranter.setWiredMediaVolumeDirect(any()) } returns true

            applier().reapplyHeadphoneVolume(on)
            runCurrent()

            coVerify { ShizukuGranter.setWiredMediaVolumeDirect(25) }
            coVerify(exactly = 0) { ShizukuGranter.setMediaVolumeDirect(any()) }
        } finally {
            unmockkObject(ShizukuGranter)
        }
    }

    @Test
    fun offOrUnset_doesNothing() = runTest {
        applier().reapplyHeadphoneVolume(on.copy(reapplyVolumeOnHeadphones = false))
        applier().reapplyHeadphoneVolume(on.copy(reapplyVolumeOnHeadphones = null))

        verifyUntouched()
    }

    @Test
    fun noVolume_doesNothing() = runTest {
        applier().reapplyHeadphoneVolume(on.copy(volumeMedia = null))

        verifyUntouched()
    }

    @Test
    fun noWriteSettings_doesNothing() = runTest {
        every { checker.canWriteSettings() } returns false

        applier().reapplyHeadphoneVolume(on)

        verifyUntouched()
    }

    @Test
    fun overrideAlreadyUsed_stillSetsAndKeepsSession() = runTest {
        every { session.isActive() } returns true

        applier().reapplyHeadphoneVolume(on.copy(volumeMediaOverride = true))

        verify { am.setStreamVolume(AudioManager.STREAM_MUSIC, 25, 0) }
        verify(exactly = 0) { session.clear() }
        verify(exactly = 0) { session.setActive() }
    }
}
