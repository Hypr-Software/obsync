package com.hypr.obsync.data.github

import okhttp3.OkHttpClient

internal object HttpLoggingFactory {
    fun applyDebugLogging(builder: OkHttpClient.Builder): OkHttpClient.Builder = builder
}
