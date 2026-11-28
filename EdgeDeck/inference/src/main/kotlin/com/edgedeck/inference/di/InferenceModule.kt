package com.edgedeck.inference.di

import com.edgedeck.domain.CompatibilityChecker
import com.edgedeck.domain.DefaultCompatibilityChecker
import com.edgedeck.domain.DeviceProbe
import com.edgedeck.domain.InferenceEngine
import com.edgedeck.domain.ModelInspector
import com.edgedeck.inference.AndroidDeviceProbe
import com.edgedeck.inference.LiteRtInferenceEngine
import com.edgedeck.inference.LiteRtModelInspector
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

val inferenceModule = module {
    single<DeviceProbe> { AndroidDeviceProbe(androidContext()) }
    single<ModelInspector> { LiteRtModelInspector() }
    single<CompatibilityChecker> { DefaultCompatibilityChecker() }
    single<InferenceEngine> { LiteRtInferenceEngine(androidContext(), get()) }
}
