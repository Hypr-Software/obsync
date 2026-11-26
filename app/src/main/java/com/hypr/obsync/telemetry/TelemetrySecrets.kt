package com.hypr.obsync.telemetry

import com.hypr.obsync.BuildConfig

internal object TelemetrySecrets {
    val HOST: String = BuildConfig.BETTER_STACK_HOST
    val TOKEN: String = BuildConfig.BETTER_STACK_TOKEN
}
