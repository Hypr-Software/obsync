package com.hypr.obsync.security

import android.content.Context
import android.util.Base64
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.IntegrityTokenRequest
import com.hypr.obsync.BuildConfig
import com.hypr.obsync.config.DistributionConfig
import okhttp3.Interceptor
import okhttp3.Response
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Fetches a Google Play Integrity token for calls to the Obsync backend proxy.
 *
 * Returns null gracefully when [DistributionConfig.isGitHubDist] is true,
 * when [BuildConfig.PLAY_CLOUD_PROJECT_NUMBER] is not configured, or when
 * Google Play Services is unavailable (e.g. local debug builds or emulators).
 * The backend controls strict enforcement via the server-side
 * `ENFORCE_PLAY_INTEGRITY` secret.
 */
object PlayIntegrityHelper {
    const val HEADER_NAME = "X-Play-Integrity-Token"
    private const val TOKEN_TIMEOUT_SECONDS = 4L

    private fun parseCloudProjectNumber(): Long? {
        if (DistributionConfig.isGitHubDist) return null
        val raw = BuildConfig.PLAY_CLOUD_PROJECT_NUMBER.trim()
        if (raw.isEmpty() || raw.contains("DEFAULT_VALUE", ignoreCase = true)) return null
        return raw.toLongOrNull()?.takeIf { it > 0L }
    }

    fun requestTokenBlocking(context: Context, binding: String): String? {
        if (DistributionConfig.isGitHubDist) return null
        val projectNumber = parseCloudProjectNumber() ?: return null
        return runCatching {
            val nonce = computeNonce(binding)
            val manager = IntegrityManagerFactory.create(context.applicationContext)
            val request = IntegrityTokenRequest.builder()
                .setCloudProjectNumber(projectNumber)
                .setNonce(nonce)
                .build()

            val latch = CountDownLatch(1)
            val resultRef = AtomicReference<String?>(null)
            manager.requestIntegrityToken(request)
                .addOnSuccessListener { response ->
                    resultRef.set(response.token())
                    latch.countDown()
                }
                .addOnFailureListener {
                    latch.countDown()
                }
            latch.await(TOKEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            resultRef.get()
        }.getOrNull()
    }

    fun createOkHttpInterceptor(context: Context): Interceptor = Interceptor { chain ->
        val request = chain.request()
        val binding = "${request.method}:${request.url.encodedPath}:${System.currentTimeMillis() / 30_000L}"
        val token = requestTokenBlocking(context, binding)
        val nextRequest = if (!token.isNullOrBlank()) {
            request.newBuilder().header(HEADER_NAME, token).build()
        } else {
            request
        }
        chain.proceed(nextRequest)
    }

    private fun computeNonce(binding: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(binding.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}
