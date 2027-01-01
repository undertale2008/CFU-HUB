package com.campushub.app

import android.app.Application
import com.campushub.core.common.commonModule
import com.campushub.core.data.SettingsStore
import com.campushub.core.data.dataModule
import com.campushub.service.chaoxing.chaoxingModule
import com.campushub.service.contract.ServiceRegistry
import com.campushub.service.daomeng.daomengModule
import com.campushub.service.pangguai.pangguaiModule
import com.campushub.service.quzhi.quzhiModule
import com.campushub.service.tmall.tmallModule
import com.campushub.service.wanxiao.wanxiaoModule
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.logger.Level
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class CampusHubApplication : Application() {

    val registry: ServiceRegistry
        get() = GlobalContext.get().get()

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidLogger(Level.ERROR)
            androidContext(this@CampusHubApplication)
            modules(
                commonModule,
                dataModule,
                appModule,
                chaoxingModule,
                tmallModule,
                wanxiaoModule,
                daomengModule,
                pangguaiModule,
                quzhiModule,
            )
        }
        observeTestMode()
    }

    private fun observeTestMode() {
        val settingsStore = GlobalContext.get().get<SettingsStore>()
        applicationScope.launch {
            settingsStore.settings
                .map { it.testMode }
                .distinctUntilChanged()
                .collect { enabled ->
                    if (enabled) {
                        TestModeLogRecorder.start(this@CampusHubApplication)
                        TestModeLogService.start(this@CampusHubApplication)
                    } else {
                        TestModeLogRecorder.stop()
                        TestModeLogService.stop(this@CampusHubApplication)
                    }
                }
        }
    }
}
