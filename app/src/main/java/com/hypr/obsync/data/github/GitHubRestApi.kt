package com.hypr.obsync.data.github

import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.Path
import retrofit2.http.Query

interface GitHubRestApi {
    @Headers(
        "Accept: application/vnd.github+json",
        "X-GitHub-Api-Version: 2022-11-28",
    )
    @GET("user")
    suspend fun getAuthenticatedUser(
        @Header("Authorization") bearerToken: String,
    ): Response<GitHubUserDto>

    @Headers(
        "Accept: application/vnd.github+json",
        "X-GitHub-Api-Version: 2022-11-28",
    )
    @GET("user/installations")
    suspend fun getUserInstallations(
        @Header("Authorization") bearerToken: String,
        @Query("per_page") perPage: Int = 50,
    ): Response<UserInstallationsResponse>

    @Headers(
        "Accept: application/vnd.github+json",
        "X-GitHub-Api-Version: 2022-11-28",
    )
    @GET("user/installations/{installation_id}/repositories")
    suspend fun getInstallationRepositories(
        @Header("Authorization") bearerToken: String,
        @Path("installation_id") installationId: Long,
        @Query("per_page") perPage: Int = 100,
        @Query("page") page: Int = 1,
    ): Response<InstallationRepositoriesResponse>

    @Headers(
        "Accept: application/vnd.github+json",
        "X-GitHub-Api-Version: 2022-11-28",
    )
    @GET("user/repos")
    suspend fun getUserRepositories(
        @Header("Authorization") bearerToken: String,
        @Query("sort") sort: String = "updated",
        @Query("direction") direction: String = "desc",
        @Query("per_page") perPage: Int = 100,
        @Query("page") page: Int = 1,
        @Query("affiliation") affiliation: String = "owner,collaborator",
    ): Response<List<GitHubRepoDto>>

    @Headers(
        "Accept: application/vnd.github+json",
        "X-GitHub-Api-Version: 2022-11-28",
    )
    @GET("repos/{owner}/{repo}")
    suspend fun getRepository(
        @Header("Authorization") bearerToken: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
    ): Response<GitHubRepoDto>

    @Headers(
        "Accept: application/vnd.github+json",
        "X-GitHub-Api-Version: 2022-11-28",
    )
    @GET("repos/{owner}/{repo}/commits/{branch}")
    suspend fun getBranchHeadCommit(
        @Header("Authorization") bearerToken: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("branch") branch: String,
        @Header("If-None-Match") ifNoneMatch: String? = null,
    ): Response<GitHubCommitHeadDto>
}
