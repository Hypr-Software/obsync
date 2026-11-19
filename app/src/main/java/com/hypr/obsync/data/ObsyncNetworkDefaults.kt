package com.hypr.obsync.data

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared process-wide JSON and HTTP infrastructure so GitHub REST, OAuth,
 * telemetry ingest, and crash reporting share one connection pool and adapter cache.
 */
object ObsyncNetworkDefaults {
    val moshi: Moshi by lazy { Moshi.Builder().build() }

    val stringAnyMapType by lazy {
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
