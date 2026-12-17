package com.example.auth

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.FirebaseApp

private const val TAG = "ObsyncAppCheck"

/**
 * Configures Firebase App Check before any UI or Firebase auth operations run.
 * Delegates provider installation to the build-variant-specific installer so
 * debug App Check dependencies are excluded from release builds.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        installPlatformAppCheckProvider(context, intent)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}
