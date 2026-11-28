package com.edgedeck.inference

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import com.edgedeck.domain.DeviceProbe
import com.edgedeck.domain.DeviceProfile
import com.edgedeck.domain.DeviceSnapshot
import com.edgedeck.domain.Metric
import com.edgedeck.domain.MetricSource
import com.edgedeck.domain.NpuRuntimeFacts
import com.edgedeck.domain.QualcommNpu
import com.edgedeck.domain.SocCatalog
import com.edgedeck.domain.SocVendor
import java.io.File

/** Device facts and live telemetry, read only from Android platform APIs. */
class AndroidDeviceProbe(private val context: Context) : DeviceProbe {

    private val activityManager = context.getSystemService(ActivityManager::class.java)
    private val powerManager = context.getSystemService(PowerManager::class.java)

    private val cachedProfile: DeviceProfile by lazy { readProfile() }

    override fun profile(): DeviceProfile = cachedProfile

    private fun readProfile(): DeviceProfile {
        val mem = ActivityManager.MemoryInfo().also { activityManager?.getMemoryInfo(it) }
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val socManufacturer = Build.SOC_MANUFACTURER.orEmpty()
        val socModel = Build.SOC_MODEL.orEmpty()
        val tensorDispatch = nativeDir != null && fileExists(File(nativeDir, RuntimeInfo.NPU_DISPATCH_LIBRARY)) == true
        val edgeTpu = anyExists(RuntimeInfo.VENDOR_EDGETPU_PATHS)
        return DeviceProfile(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            socManufacturer = socManufacturer,
            socModel = socModel,
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
            totalRamBytes = if (activityManager != null) mem.totalMem else 0L,
            npuDispatchLibraryPresent = tensorDispatch,
            vendorEdgeTpuLibraryPresent = edgeTpu,
            openClLibraryPresent = anyExists(RuntimeInfo.OPENCL_PATHS),
            runtimeVersion = RuntimeInfo.LITERT_LM_VERSION,
            npuRuntime = npuRuntimeFacts(socManufacturer, socModel, nativeDir, tensorDispatch, edgeTpu),
        )
    }

    /**
     * NPU runtime files for the device's SoC vendor. Qualcomm: LiteRT Qualcomm dispatch, QNN HTP /
     * System and the Hexagon Stub/Skel for this SoC in the native library dir, and vendor
     * libcdsprpc.so. Google Tensor: the same facts the legacy fields hold. Others: null.
     */
    private fun npuRuntimeFacts(
        socManufacturer: String,
        socModel: String,
        nativeDir: String?,
        tensorDispatch: Boolean,
        edgeTpu: Boolean?,
    ): NpuRuntimeFacts? {
        val soc = SocCatalog.identify(socManufacturer, socModel)
        fun bundled(name: String) = nativeDir != null && fileExists(File(nativeDir, name)) == true
        return when (soc.vendor) {
            SocVendor.QUALCOMM -> {
                val required = QualcommNpu.requiredRuntimeLibraries(soc.hexagon)
                NpuRuntimeFacts(
                    vendor = SocVendor.QUALCOMM,
                    dispatchLibrary = RuntimeInfo.QUALCOMM_DISPATCH_LIBRARY,
                    dispatchLibraryPresent = bundled(RuntimeInfo.QUALCOMM_DISPATCH_LIBRARY),
                    requiredRuntimeLibraries = required,
                    missingRuntimeLibraries = required.filterNot(::bundled),
                    vendorDriverLibrary = RuntimeInfo.QUALCOMM_FASTRPC_PATH,
                    vendorDriverPresent = fileExists(File(RuntimeInfo.QUALCOMM_FASTRPC_PATH)),
                )
            }
            SocVendor.GOOGLE_TENSOR -> NpuRuntimeFacts(
                vendor = SocVendor.GOOGLE_TENSOR,
                dispatchLibrary = RuntimeInfo.NPU_DISPATCH_LIBRARY,
                dispatchLibraryPresent = tensorDispatch,
                vendorDriverLibrary = RuntimeInfo.VENDOR_EDGETPU_PATHS.first(),
                vendorDriverPresent = edgeTpu,
            )
            else -> null
        }
    }

    /** true if any path exists, false if all were checked and none exists, null if a check was denied. */
    private fun anyExists(paths: List<String>): Boolean? {
        var undetermined = false
        for (p in paths) {
            when (fileExists(File(p))) {
                true -> return true
                null -> undetermined = true
                false -> Unit
            }
        }
        return if (undetermined) null else false
    }

    private fun fileExists(f: File): Boolean? = try { f.exists() } catch (_: SecurityException) { null }

    override fun snapshot(): DeviceSnapshot {
        val am = activityManager
        val mem = am?.let { ActivityManager.MemoryInfo().also(it::getMemoryInfo) }
        return DeviceSnapshot(
            appPssKb = measure { Debug.getPss() },
            nativeHeapAllocatedBytes = measure { Debug.getNativeHeapAllocatedSize() },
            availRamBytes = mem?.let { Metric.Measured(it.availMem, MetricSource.ANDROID_API) }
                ?: Metric.Unavailable("ActivityManager unavailable"),
            lowMemory = mem?.let { Metric.Measured(it.lowMemory, MetricSource.ANDROID_API) }
                ?: Metric.Unavailable("ActivityManager unavailable"),
            thermalStatus = thermalStatus(),
            thermalHeadroom = thermalHeadroom(),
            batteryTempC = batteryTemp(),
        )
    }

    private fun <T> measure(read: () -> T): Metric<T> = try {
        Metric.Measured(read(), MetricSource.ANDROID_API)
    } catch (t: Throwable) {
        Metric.Unavailable(t.message ?: t.javaClass.simpleName)
    }

    private fun thermalStatus(): Metric<String> {
        val pm = powerManager ?: return Metric.Unavailable("PowerManager unavailable")
        return try {
            Metric.Measured(thermalStatusName(pm.currentThermalStatus), MetricSource.ANDROID_API)
        } catch (t: Throwable) {
            Metric.Unavailable(t.message ?: "currentThermalStatus failed")
        }
    }

    private fun thermalHeadroom(): Metric<Float> {
        val pm = powerManager ?: return Metric.Unavailable("PowerManager unavailable")
        return try {
            val h = pm.getThermalHeadroom(THERMAL_FORECAST_SECONDS)
            if (h.isNaN()) Metric.Unavailable("getThermalHeadroom returned NaN (unsupported or called too often)")
            else Metric.Measured(h, MetricSource.ANDROID_API)
        } catch (t: Throwable) {
            Metric.Unavailable(t.message ?: "getThermalHeadroom failed")
        }
    }

    private fun batteryTemp(): Metric<Float> {
        val intent: Intent? = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (t: Throwable) {
            return Metric.Unavailable(t.message ?: "ACTION_BATTERY_CHANGED unavailable")
        }
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        return if (tenths == Int.MIN_VALUE) Metric.Unavailable("Battery temperature not reported")
        else Metric.Measured(tenths / 10f, MetricSource.ANDROID_API)
    }

    companion object {
        const val THERMAL_FORECAST_SECONDS = 10

        fun thermalStatusName(status: Int): String = when (status) {
            PowerManager.THERMAL_STATUS_NONE -> "NONE"
            PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
            PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
            PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
            PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
            else -> "UNKNOWN($status)"
        }
    }
}
