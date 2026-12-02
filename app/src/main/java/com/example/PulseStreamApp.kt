package com.example

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.example.data.local.MediaCacheProvider
import com.example.data.local.PulseDatabase
import com.example.data.local.WidgetPreferencesStore
import com.example.data.remote.YouTubeRepository
import com.example.player.PlayerController
import java.util.concurrent.atomic.AtomicInteger

class PulseStreamApp : Application() {
    private val startedActivities = AtomicInteger(0)
    val isAppInForeground: Boolean
        get() = startedActivities.get() > 0

    val database: PulseDatabase by lazy { PulseDatabase.getInstance(this) }
    val mediaCacheProvider: MediaCacheProvider by lazy { MediaCacheProvider(this) }
    val widgetPreferencesStore: WidgetPreferencesStore by lazy { WidgetPreferencesStore(this) }
    val youtubeRepository: YouTubeRepository by lazy { YouTubeRepository(widgetPreferencesStore) }
    val playerController: PlayerController by lazy {
        PlayerController(
            context = this,
            cachedTrackDao = database.cachedTrackDao(),
            mediaCacheProvider = mediaCacheProvider,
            youtubeRepository = youtubeRepository,
            preferencesStore = widgetPreferencesStore,
            isAppInForegroundProvider = { isAppInForeground }
        ).also { controller ->
            mediaCacheProvider.unresolvedUriResolver = { rawUrl ->
                controller.resolveWatchUriBlocking(rawUrl)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities.incrementAndGet()
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities.updateAndGet { count -> (count - 1).coerceAtLeast(0) }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    override fun onTerminate() {
        playerController.release()
        super.onTerminate()
    }
}
