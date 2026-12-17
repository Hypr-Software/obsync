package com.example.telemetry

import com.example.BuildConfig

internal object TelemetrySecrets {
    val HOST: String = BuildConfig.BETTER_STACK_HOST
    val TOKEN: String = BuildConfig.BETTER_STACK_TOKEN
}
