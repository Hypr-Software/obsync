package com.hypr.obsync.sync.timing

import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import com.hypr.obsync.data.prefs.TimingPreset
import com.hypr.obsync.sync.NetworkMonitor

enum class NetworkPosture {
    WIFI_FULL,
    CELLULAR_LEAN,
    OFFLINE,
}

enum class PolicyPostureLabel {
    WIFI_FULL,
    CELLULAR_LEAN,
    BATTERY_SAVER,
    THERMAL_THROTTLED,
    RESTRICTED,
    OFFLINE,
}

/**
 * Snapshot of current network, battery, thermal, and standby conditions.
 * Pure Kotlin value object so decision logic is 100% testable on the JVM.
 */
data class EnvironmentPosture(
    val network: NetworkPosture = NetworkPosture.WIFI_FULL,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val isPowerSaveMode: Boolean = false,
    val thermalStatus: Int = PowerManager.THERMAL_STATUS_NONE,
    val standbyBucket: Int = UsageStatsManager.STANDBY_BUCKET_ACTIVE,
) {
    val isOnline: Boolean
        get() = network != NetworkPosture.OFFLINE

    val isLowBattery: Boolean
        get() = !isCharging && batteryPercent in 1..LOW_BATTERY_THRESHOLD_PCT

    val isThermalThrottled: Boolean
        get() = thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE

    val isStandbyRestricted: Boolean
        get() = standbyBucket >= UsageStatsManager.STANDBY_BUCKET_RARE

    val isHealthyForSpeculativePrefetch: Boolean
        get() = network == NetworkPosture.WIFI_FULL &&
            !isPowerSaveMode &&
            !isThermalThrottled &&
            !isStandbyRestricted &&
            !isLowBattery

    val isHealthyForAdaptiveGrace: Boolean
        get() = isOnline && !isPowerSaveMode && !isThermalThrottled

    val policyLabel: PolicyPostureLabel
        get() = when {
            !isOnline -> PolicyPostureLabel.OFFLINE
            isThermalThrottled -> PolicyPostureLabel.THERMAL_THROTTLED
            isPowerSaveMode -> PolicyPostureLabel.BATTERY_SAVER
            isStandbyRestricted -> PolicyPostureLabel.RESTRICTED
            network == NetworkPosture.CELLULAR_LEAN -> PolicyPostureLabel.CELLULAR_LEAN
            else -> PolicyPostureLabel.WIFI_FULL
        }

    val effectiveTimingPreset: TimingPreset
        get() = when {
            isPowerSaveMode -> TimingPreset.ECO
            isCharging -> TimingPreset.INSTANT
            else -> TimingPreset.BALANCED
        }

    companion object {
        const val LOW_BATTERY_THRESHOLD_PCT = 20
    }
}

interface EnvironmentPostureProvider {
    fun currentPosture(): EnvironmentPosture
}

class AndroidEnvironmentPostureProvider(
    private val context: Context,
) : EnvironmentPostureProvider {

    override fun currentPosture(): EnvironmentPosture {
        val network = readNetworkPosture()
        val (batteryPct, isCharging) = readBatteryState()
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isPowerSave = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
        val thermal = runCatching {
            pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
        val standby = readStandbyBucket()

        return EnvironmentPosture(
            network = network,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            isPowerSaveMode = isPowerSave,
            thermalStatus = thermal,
            standbyBucket = standby,
        )
    }

    private fun readNetworkPosture(): NetworkPosture {
        if (!NetworkMonitor.isOnline(context)) return NetworkPosture.OFFLINE
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkPosture.CELLULAR_LEAN
        val network = cm.activeNetwork ?: return NetworkPosture.OFFLINE
        val caps = cm.getNetworkCapabilities(network) ?: return NetworkPosture.OFFLINE
        val isUnmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val isWifiOrEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        return if (isUnmetered && isWifiOrEth) {
            NetworkPosture.WIFI_FULL
        } else {
            NetworkPosture.CELLULAR_LEAN
        }
    }

    private fun readBatteryState(): Pair<Int, Boolean> {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            ?: return 100 to false
        val capacity = runCatching {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        }.getOrDefault(100).takeIf { it in 0..100 } ?: 100
        val charging = runCatching { bm.isCharging }.getOrDefault(false)
        return capacity to charging
    }

    private fun readStandbyBucket(): Int {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return UsageStatsManager.STANDBY_BUCKET_ACTIVE
        return runCatching { usm.appStandbyBucket }.getOrDefault(UsageStatsManager.STANDBY_BUCKET_ACTIVE)
    }
}
