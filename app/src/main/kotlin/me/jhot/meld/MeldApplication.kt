package me.jhot.meld

import android.app.Application
import android.app.Notification
import android.app.ForegroundServiceStartNotAllowedException
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.UserManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.room.Room
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import me.jhot.meld.data.db.ActiveDatabase
import me.jhot.meld.data.db.MeldDatabase
import me.jhot.meld.receiver.NtfyReceiver
import me.jhot.meld.service.AndroidDenySource
import me.jhot.meld.service.AndroidPackageState
import me.jhot.meld.service.BlockDenyList
import me.jhot.meld.service.BroadcastBlockedAppsNotifier
import me.jhot.meld.service.BroadcastModesChangedNotifier
import me.jhot.meld.service.ImportExportService
import me.jhot.meld.service.MeldForegroundService
import me.jhot.meld.service.ModeRepository
import me.jhot.meld.service.OverrideSessionStore
import me.jhot.meld.service.PermissionChecker
import me.jhot.meld.service.ReconcileTriggers
import me.jhot.meld.service.SettingsApplier
import me.jhot.meld.service.ShizukuGranter
import me.jhot.meld.service.ShizukuPackageSuspender
import me.jhot.meld.service.SoundDoseKeeper
import me.jhot.meld.service.driveAlert
import me.jhot.meld.service.SuspendedPackagesStore
import me.jhot.meld.service.SuspensionReconciler
import me.jhot.meld.service.toOutputDevice
import me.jhot.meld.service.HeadphoneVolumeWatcher
import me.jhot.meld.shortcut.AndroidShortcutGateway
import me.jhot.meld.shortcut.ShortcutPublisher
import me.jhot.meld.tasker.TaskerBridge
import rikka.shizuku.Shizuku

class MeldApplication : Application() {

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: MeldDatabase by lazy {
        Room.databaseBuilder(this, MeldDatabase::class.java, "meld.db")
            .addMigrations(MeldDatabase.MIGRATION_1_2, MeldDatabase.MIGRATION_2_3, MeldDatabase.MIGRATION_3_4)
            .build()
    }

    /** Device-protected storage — accessible before user unlock (for BootReceiver). */
    val activeDatabase: ActiveDatabase by lazy {
        val deviceContext = createDeviceProtectedStorageContext()
        Room.databaseBuilder(deviceContext, ActiveDatabase::class.java, "active.db").build()
    }

    /** Device-protected storage — the suspension record must be readable before user unlock. */
    val suspendedPackagesStore: SuspendedPackagesStore by lazy {
        SuspendedPackagesStore(
            createDeviceProtectedStorageContext()
                .getSharedPreferences("meld_suspended", Context.MODE_PRIVATE),
        )
    }

    val overrideSessionStore: OverrideSessionStore by lazy {
        OverrideSessionStore(getSharedPreferences("meld_prefs", Context.MODE_PRIVATE))
    }

    val permissionChecker: PermissionChecker by lazy { PermissionChecker(this) }

    val suspensionReconciler: SuspensionReconciler by lazy {
        SuspensionReconciler(
            suspendedPackagesStore,
            ShizukuPackageSuspender(),
            AndroidPackageState(this),
            BlockDenyList(AndroidDenySource(this)),
        )
    }

    private val blockedAppsNotifier = BroadcastBlockedAppsNotifier(
        isSharingEnabled = { true },
        send = { intent, permission -> sendBroadcast(intent, permission) },
    )

    /** At most one delayed suspension retry is pending; a new request replaces the old one. */
    @Volatile
    private var retryJob: Job? = null

    private fun scheduleSuspensionRetry(delayMs: Long) {
        synchronized(this) {
            retryJob?.cancel()
            val job = applicationScope.launch(start = CoroutineStart.LAZY) {
                try {
                    delay(delayMs)
                    try {
                        modeRepository.resolveAndApply()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Suspension retry failed", e)
                        // The retry itself failed, so fall back to a timer-driven revisit.
                        reconcileTriggers.onTrigger()
                    }
                } finally {
                    synchronized(this@MeldApplication) {
                        if (retryJob === coroutineContext[Job]) retryJob = null
                    }
                }
            }
            retryJob = job
            job.start()
        }
    }

    val soundDoseKeeper: SoundDoseKeeper by lazy {
        SoundDoseKeeper(applicationScope) {
            ShizukuGranter.hasPermission() && ShizukuGranter.resetSoundDose()
        }
    }

    val settingsApplier: SettingsApplier by lazy {
        SettingsApplier(
            this,
            permissionChecker,
            overrideSessionStore,
            applicationScope,
            suspensionReconciler,
            hasShizuku = { ShizukuGranter.hasPermission() },
            recordedPackages = { suspendedPackagesStore.all() },
            onBlockedChanged = { blockedAppsNotifier.onChanged(it) },
            scheduleRetry = ::scheduleSuspensionRetry,
            soundDoseKeeper = soundDoseKeeper,
        )
    }

    val modeRepository: ModeRepository by lazy {
        ModeRepository(
            modeDao = database.modeDao(),
            activeModeDao = activeDatabase.activeModeDao(),
            exclusivityGroupDao = database.exclusivityGroupDao(),
            settingsApplier = settingsApplier,
            scope = applicationScope,
            notifier = BroadcastModesChangedNotifier(
                isSharingEnabled = { true },
                send = { intent, permission -> sendBroadcast(intent, permission) },
            ),
        )
    }

    val importExportService: ImportExportService by lazy {
        ImportExportService(database.modeDao(), database.exclusivityGroupDao(), this)
    }

    val reconcileTriggers: ReconcileTriggers by lazy {
        ReconcileTriggers(
            reconcile = { modeRepository.resolveAndApply() },
            scope = applicationScope,
            isUnlocked = { getSystemService(UserManager::class.java)!!.isUserUnlocked },
        )
    }

    /**
     * Nothing opens the database here: the flow is cold, so [database] is only touched once the
     * publisher collects it, which happens after the user is unlocked.
     */
    val shortcutPublisher: ShortcutPublisher by lazy {
        ShortcutPublisher(
            modes = flow { emitAll(database.modeDao().getAll()) },
            gateway = { AndroidShortcutGateway(this) },
            scope = applicationScope,
        )
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        // startForegroundService() is safe for most process-creation contexts:
        //   • User opens the app (MainActivity) — always foreground, always exempt.
        //   • After a reboot — LOCKED_BOOT_COMPLETED is an exempt broadcast; the OS grants
        //     the FGS start exemption to the whole process before Application.onCreate() runs.
        //   • NtfyReceiver can't wake a dead process (dynamically registered).
        //
        // Non-exempt background triggers — Tasker FIRE_SETTING / QUERY_CONDITION broadcasts
        // and IntentReceiver's meld.intent.SET_MODE — do NOT grant an FGS start exemption.
        // Without the catch, the exception propagates through Application.onCreate() and
        // crashes the entire process before NtfyReceiver registers or TaskerBridge starts.
        // Catching here lets those initializations complete; the FGS will be started by
        // the next exempt trigger (reboot via BootReceiver, or user opening the app).
        try {
            startForegroundService(Intent(this, MeldForegroundService::class.java))
        } catch (e: ForegroundServiceStartNotAllowedException) {
            Log.w(TAG, "FGS start blocked by background restriction; will retry on next allowed trigger", e)
        }
        ContextCompat.registerReceiver(
            this,
            NtfyReceiver(),
            IntentFilter(NtfyReceiver.ACTION_NTFY_MESSAGE),
            ContextCompat.RECEIVER_EXPORTED,
        )
        TaskerBridge(this, applicationScope).start()
        startShortcutPublisherWhenUnlocked()
        reconcileTriggers.start(this)
        startHeadphoneVolumeWatcher()
        startSoundDoseAlert()
        // Apply active modes even if the foreground service was blocked and Shizuku is down;
        // otherwise nothing would ask for protection, or report that it is missing.
        reconcileTriggers.onTrigger()
    }

    private fun startHeadphoneVolumeWatcher() {
        val am = getSystemService(AudioManager::class.java)!! // Non-null: minSdk 31.
        HeadphoneVolumeWatcher(
            scope = applicationScope,
            reapply = { stillConnected ->
                // meld.db is unreadable until the user unlocks.
                if (getSystemService(UserManager::class.java)!!.isUserUnlocked) {
                    modeRepository.reapplyHeadphoneVolume(stillConnected)
                }
            },
            currentOutputs = {
                am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.toOutputDevice() }
            },
        ).start(this)
    }

    /**
     * A separate, alerting notification: the foreground one is silent and labelled safe to
     * disable, so a failure shown there could go unnoticed for a whole gig.
     */
    private fun startSoundDoseAlert() {
        Shizuku.addBinderReceivedListenerSticky { soundDoseKeeper.onShizukuChanged() }
        Shizuku.addBinderDeadListener { soundDoseKeeper.onShizukuChanged() }

        val nm = getSystemService(NotificationManager::class.java)!! // Non-null: minSdk 31.
        applicationScope.launch {
            soundDoseKeeper.failing.driveAlert(
                post = { nm.notify(SOUND_DOSE_NOTIFICATION_ID, buildSoundDoseAlert()) },
                cancel = { nm.cancel(SOUND_DOSE_NOTIFICATION_ID) },
            )
        }
    }

    private fun buildSoundDoseAlert(): Notification {
        val tapIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val tap = PendingIntent.getActivity(
            this, 0, tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = "Volume drop protection is not working - check Shizuku"
        return NotificationCompat.Builder(this, SOUND_DOSE_CHANNEL_ID)
            .setContentTitle("Meld")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentIntent(tap)
            .build()
    }

    /**
     * ShortcutManager and meld.db are unavailable before the first unlock, and the process can
     * start at LOCKED_BOOT_COMPLETED.
     */
    private fun startShortcutPublisherWhenUnlocked() {
        val userManager = getSystemService(UserManager::class.java)!!
        if (userManager.isUserUnlocked) {
            shortcutPublisher.start()
            return
        }

        lateinit var receiver: BroadcastReceiver
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_USER_UNLOCKED) return
                unregisterReceiver(receiver)
                shortcutPublisher.start()
            }
        }
        ContextCompat.registerReceiver(
            this,
            receiver,
            IntentFilter(Intent.ACTION_USER_UNLOCKED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // The user may have unlocked between the first check and registering the receiver.
        if (userManager.isUserUnlocked) {
            unregisterReceiver(receiver)
            shortcutPublisher.start()
        }
    }

    companion object {
        private const val TAG = "MeldApplication"
        private const val SOUND_DOSE_CHANNEL_ID = "meld_volume_protection"
        private const val SOUND_DOSE_NOTIFICATION_ID = 2
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java)!! // Non-null: minSdk 31 guarantees NotificationManager is always available.
        // One-time cleanup: delete the v1 channel which was created with IMPORTANCE_MIN.
        // Android ignores importance updates on existing channels, so the old channel would
        // suppress the notification. Deleting it here is safe — deleteNotificationChannel is a
        // no-op once it's gone, so this runs harmlessly on every future launch.
        nm.deleteNotificationChannel(MeldForegroundService.CHANNEL_ID_V1)
        val channel = NotificationChannel(
            MeldForegroundService.CHANNEL_ID,
            "Background service",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps Meld running in the background to receive ntfy automation messages. Safe to disable — this notification has no other purpose."
        }
        nm.createNotificationChannel(channel)
        nm.createNotificationChannel(
            NotificationChannel(
                SOUND_DOSE_CHANNEL_ID,
                "Volume protection",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "Warns when Meld cannot stop Android lowering media volume." },
        )
    }
}
