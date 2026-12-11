package com.edgedeck.app.work

import com.edgedeck.app.crash.CrashLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** Application-lifetime work: imports, generation, the background-work registry, idle unload and the crash log. */
val workModule = module {
    single(named(WORK_SCOPE)) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    single { ImportManager(get(), get(named(WORK_SCOPE))) }
    single { GenerationHost(get(named(WORK_SCOPE))) }
    single { BackgroundWork(get(), get(), get(), get(named(WORK_SCOPE))) }
    single { IdleUnloader(get(), get(), get(), get(), get(named(WORK_SCOPE))) }
    single { CrashLog(androidContext()) }
}

const val WORK_SCOPE = "work_scope"
