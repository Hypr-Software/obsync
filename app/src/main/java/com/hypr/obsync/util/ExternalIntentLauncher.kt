package com.hypr.obsync.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.browser.customtabs.CustomTabsIntent
import com.hypr.obsync.ObsyncApplication
import com.hypr.obsync.R

/**
 * Centralized launcher for Android Settings and Custom Tabs intents with
 * fallback handling and structured telemetry error reporting.
 */
object ExternalIntentLauncher {

    fun launchWithFallback(
        context: Context,
        primaryIntent: Intent,
        fallbackIntent: Intent? = null,
        eventType: String,
        fallbackErrorRes: Int,
        telemetryContext: Map<String, String> = emptyMap(),
        onError: (String) -> Unit,
    ) {
        val primaryResult = runCatching { context.startActivity(primaryIntent) }
        if (primaryResult.isSuccess) return

        val finalError = if (fallbackIntent != null) {
            runCatching { context.startActivity(fallbackIntent) }.exceptionOrNull() ?: return
        } else {
            primaryResult.exceptionOrNull() ?: return
        }

        val message = finalError.localizedMessage ?: context.getString(fallbackErrorRes)
        (context.applicationContext as? ObsyncApplication)?.container?.telemetryClient?.recordError(
            eventType = eventType,
            message = message,
            throwable = finalError,
            context = telemetryContext,
        )
        onError(message)
    }

    fun openAllFilesAccess(context: Context, onError: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        launchWithFallback(
            context = context,
            primaryIntent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ),
            fallbackIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            eventType = "settings_intent_error",
            fallbackErrorRes = R.string.error_open_all_files_settings,
            telemetryContext = mapOf("permission" to "storage"),
            onError = onError,
        )
    }

    fun openAccessibilitySettings(context: Context, onError: (String) -> Unit) {
        launchWithFallback(
            context = context,
            primaryIntent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            eventType = "settings_intent_error",
            fallbackErrorRes = R.string.error_open_accessibility_settings,
            telemetryContext = mapOf("permission" to "accessibility"),
            onError = onError,
        )
    }

    fun openBatteryOptimizationRequest(context: Context, onError: (String) -> Unit) {
        launchWithFallback(
            context = context,
            primaryIntent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}"),
            ),
            fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            eventType = "settings_intent_error",
            fallbackErrorRes = R.string.error_open_battery_settings,
            telemetryContext = mapOf("permission" to "battery"),
            onError = onError,
        )
    }

    fun openBatteryOptimizationList(context: Context, onError: (String) -> Unit) {
        launchWithFallback(
            context = context,
            primaryIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            eventType = "settings_intent_error",
            fallbackErrorRes = R.string.error_open_battery_settings,
            telemetryContext = mapOf("permission" to "battery"),
            onError = onError,
        )
    }

    fun openUrlInCustomTab(context: Context, url: String, onError: (String) -> Unit) {
        val targetUri = Uri.parse(url)
        val tabResult = runCatching {
            CustomTabsIntent.Builder().build().launchUrl(context, targetUri)
        }
        if (tabResult.isSuccess) return
        launchWithFallback(
            context = context,
            primaryIntent = Intent(Intent.ACTION_VIEW, targetUri),
            eventType = "browser_intent_error",
            fallbackErrorRes = R.string.error_open_github_picker,
            onError = onError,
        )
    }
}
