package com.knj.keyweave

import android.app.Application
import com.knj.keyweave.model.ConfigStore
import com.knj.keyweave.runtime.MapperRuntime
import com.knj.keyweave.tourbox.TourBoxConnectionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MapperApplication : Application() {
    internal lateinit var configStore: ConfigStore
        private set
    internal lateinit var usageStatsStore: com.knj.keyweave.model.UsageStatsStore
        private set
    internal lateinit var inputUsageStatsStore: com.knj.keyweave.model.InputUsageStatsStore
        private set
    internal lateinit var runtime: MapperRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        configStore = ConfigStore(filesDir)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        usageStatsStore = com.knj.keyweave.model.UsageStatsStore(filesDir.resolve("usage-statistics"), scope)
        inputUsageStatsStore = com.knj.keyweave.model.InputUsageStatsStore(filesDir.resolve("usage-statistics"), scope)
        runtime = MapperRuntime(this, configStore, scope)
        scope.launch {
            runtime.actionEvents.collect { event ->
                if (configStore.config.value.feedbackSettings.statisticsEnabled) {
                    usageStatsStore.record(event.usage)
                }
            }
        }
        scope.launch {
            runtime.inputUsageEvents.collect { event ->
                if (configStore.config.value.feedbackSettings.statisticsEnabled) {
                    inputUsageStatsStore.record(event)
                }
            }
        }
        scope.launch {
            runtime.tourBox.status.map { it.connected }.distinctUntilChanged().collect { connected ->
                if (connected) ensureTourBoxForeground()
            }
        }
    }

    internal fun ensureTourBoxForeground() {
        if (runtime.tourBox.status.value.connected) TourBoxConnectionService.start(this)
    }
}
