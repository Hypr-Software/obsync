package com.hypr.obsync.security

import android.content.Context
import okhttp3.Interceptor

object PlayIntegrityHelper {
    const val HEADER_NAME = "X-Play-Integrity-Token"

    fun requestTokenBlocking(context: Context, binding: String): String? = null

    fun createOkHttpInterceptor(context: Context): Interceptor = Interceptor { chain -> chain.proceed(chain.request()) }
}
