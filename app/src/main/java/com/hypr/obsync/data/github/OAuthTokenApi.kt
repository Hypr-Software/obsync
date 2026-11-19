package com.hypr.obsync.data.github

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.POST

/**
 * Client for the Obsync GitHub OAuth proxy (Firebase Cloud Functions). The
 * function holds the GitHub OAuth client secret and exposes the two operations
 * that require it: exchanging an authorization code and refreshing an access
 * token. The app never sees the client secret.
 */
interface OAuthTokenApi {
    @POST("exchange")
    suspend fun exchange(@Body body: ExchangeRequest): Response<OAuthTokenResponse>

    @POST("refresh")
    suspend fun refresh(@Body body: RefreshRequest): Response<OAuthTokenResponse>
}

@JsonClass(generateAdapter = true)
data class ExchangeRequest(
    val code: String,
    val redirectUri: String,
)

@JsonClass(generateAdapter = true)
data class RefreshRequest(
    val refreshToken: String,
)

@JsonClass(generateAdapter = true)
data class OAuthTokenResponse(
    @Json(name = "access_token") val accessToken: String = "",
    @Json(name = "refresh_token") val refreshToken: String = "",
    @Json(name = "expires_in") val expiresIn: Long = 0L,
    val scope: String = "",
)
