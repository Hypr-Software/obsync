package com.hypr.obsync.telemetry

import java.io.PrintWriter
import java.io.StringWriter

object CodeLocationResolver {

    private const val APP_PACKAGE_PREFIX = "com.hypr.obsync."
    private const val TELEMETRY_PACKAGE_PREFIX = "com.hypr.obsync.telemetry."

    fun resolveFromThrowable(throwable: Throwable): String {
        val frames = buildList {
            var current: Throwable? = throwable
            var depth = 0
            while (current != null && depth < 6) {
                addAll(current.stackTrace)
                current = current.cause
                depth++
            }
        }
        return pickBestFrame(frames)
    }

    fun resolveFromCurrentStack(): String {
        val frames = Thread.currentThread().stackTrace.toList()
        val filtered = frames.filter { frame ->
            val cls = frame.className
            !cls.startsWith("java.lang.Thread") &&
                !cls.startsWith("dalvik.") &&
                !cls.startsWith("jdk.") &&
                !cls.startsWith("sun.") &&
                !cls.startsWith(TELEMETRY_PACKAGE_PREFIX)
        }
        return pickBestFrame(filtered)
    }

    fun formatStackTrace(throwable: Throwable, maxChars: Int = 6_000): String {
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        throwable.printStackTrace(pw)
        pw.flush()
        val raw = sw.toString()
        return if (raw.length > maxChars) {
            raw.take(maxChars - 3) + "..."
        } else {
            raw
        }
    }

    private fun pickBestFrame(frames: List<StackTraceElement>): String {
        val appFrame = frames.firstOrNull { frame ->
            frame.className.startsWith(APP_PACKAGE_PREFIX) &&
                !frame.className.startsWith(TELEMETRY_PACKAGE_PREFIX)
        }
        val target = appFrame ?: frames.firstOrNull() ?: return ""
        val simpleClass = target.className.substringAfterLast('.').substringBefore('$')
        val linePart = if (target.lineNumber > 0) ":${target.lineNumber}" else ""
        return "$simpleClass.${target.methodName}$linePart"
    }
}
