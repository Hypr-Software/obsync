package com.hypr.obsync.git

import android.os.Build
import java.util.concurrent.TimeUnit

internal fun Process.waitForCompat(timeout: Long, unit: TimeUnit): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        return waitFor(timeout, unit)
    }
    val deadlineNanos = System.nanoTime() + unit.toNanos(timeout)
    while (System.nanoTime() < deadlineNanos) {
        try {
            exitValue()
            return true
        } catch (_: IllegalThreadStateException) {
            Thread.sleep(25)
        }
    }
    return false
}

internal fun Process.destroyForciblyCompat() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        destroyForcibly()
    } else {
        destroy()
    }
}
