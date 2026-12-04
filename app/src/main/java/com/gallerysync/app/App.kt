package com.gallerysync.app

import android.app.Application

import com.gallerysync.app.api.BotApi
import com.gallerysync.app.data.localdb.DbHolder
import com.gallerysync.app.data.localdb.Preferences
import com.gallerysync.app.data.mediastore.LocalPhotoSource
import com.gallerysync.app.utils.coil.ImageLoaderModule
import com.gallerysync.app.utils.connectivity.ConnectivityObserver
import com.gallerysync.app.workers.WorkModule
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import android.graphics.Bitmap
import coil.Coil
import com.gallerysync.app.utils.NotificationHelper
import com.gallerysync.app.data.upload.UploadQueueRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File


class App : Application(), androidx.work.Configuration.Provider {

    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()

    override fun onCreate() {
        super.onCreate()

        Preferences.init(applicationContext)
        Preferences.getOrCreateDeviceId() // Generate device ID on first launch
        DbHolder.create(applicationContext)

        try {
            WorkModule.create(applicationContext)
        } catch (e: Exception) {
            android.util.Log.w("App", "WorkModule init skipped in headless environment: ${e.message}")
        }
        ImageLoaderModule.create(applicationContext)
        ConnectivityObserver.init(applicationContext)
        BotApi.create()

        Coil.setImageLoader(ImageLoaderModule.defaultImageLoader)
        NotificationHelper.createNotificationChannels(this)

        CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO).launch {
            try {
                com.gallerysync.app.data.localdb.recovery.InstallRecoveryManager.checkAndInitializeBaseline(applicationContext)
            } catch (e: Exception) {
                android.util.Log.e("App", "Error checking baseline on startup", e)
            }
            try {
                // On process startup, recover any interrupted IN_PROGRESS uploads immediately
                UploadQueueRepository.recoverStaleUploads(staleThresholdMs = 0L)
            } catch (e: Exception) {
                android.util.Log.e("App", "Error recovering stale uploads on startup", e)
            }
            try {
                // Ensure background auto-sync and observers are active if enabled
                if (Preferences.isTelegramConfigured() && Preferences.getBoolean(Preferences.isAutoBackupEnabledKey, true)) {
                    WorkModule.PeriodicBackup.enqueue(onlySchedule = true)
                    WorkModule.SyncMediaStore.enqueuePeriodic()
                    WorkModule.SyncMediaStore.scheduleContentObserverWork(applicationContext)
                    val pendingCount = DbHolder.database.uploadQueueDao().getPending().size
                    if (pendingCount > 0) {
                        WorkModule.PeriodicBackup.scheduleQueueProcessing(applicationContext)
                    }
                }
                if (Preferences.getBoolean(Preferences.isAutoCloudBackupEnabledKey, true)) {
                    WorkModule.DailyDatabaseBackup.enqueuePeriodic()
                }
            } catch (e: Exception) {
                android.util.Log.e("App", "Error initializing background work on startup", e)
            }
        }
    }

    }
