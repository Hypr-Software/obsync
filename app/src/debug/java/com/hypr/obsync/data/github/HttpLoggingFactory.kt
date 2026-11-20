package com.hypr.obsync.data.github

import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor

internal object HttpLoggingFactory {
    fun applyDebugLogging(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        builder.addInterceptor(
            HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
                redactHeader("Authorization")
            },
        )
}
