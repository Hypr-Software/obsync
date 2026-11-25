package com.example.data.github

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class GitHubOwnerDto(
    @Json(name = "login") val login: String,
    @Json(name = "avatar_url") val avatarUrl: String? = null,
)

@JsonClass(generateAdapter = true)
data class GitHubUserDto(
    @Json(name = "login") val login: String,
    @Json(name = "name") val name: String? = null,
    @Json(name = "email") val email: String? = null,
    @Json(name = "avatar_url") val avatarUrl: String? = null,
)

@JsonClass(generateAdapter = true)
data class GitHubRepoPermissionsDto(
    @Json(name = "admin") val admin: Boolean = false,
    @Json(name = "push") val push: Boolean = false,
    @Json(name = "pull") val pull: Boolean = true,
)

@JsonClass(generateAdapter = true)
data class GitHubRepoDto(
    @Json(name = "id") val id: Long,
    @Json(name = "name") val name: String,
    @Json(name = "full_name") val fullName: String,
    @Json(name = "owner") val owner: GitHubOwnerDto,
    @Json(name = "private") val isPrivate: Boolean = false,
    @Json(name = "clone_url") val cloneUrl: String,
    @Json(name = "default_branch") val defaultBranch: String = "main",
    @Json(name = "description") val description: String? = null,
    @Json(name = "updated_at") val updatedAt: String? = null,
    @Json(name = "size") val sizeKb: Long = 0L,
    @Json(name = "permissions") val permissions: GitHubRepoPermissionsDto? = null,
)

@JsonClass(generateAdapter = true)
data class GitHubInstallationDto(
    @Json(name = "id") val id: Long,
    @Json(name = "app_id") val appId: Long = 0L,
    @Json(name = "app_slug") val appSlug: String = "",
    @Json(name = "repository_selection") val repositorySelection: String = "selected",
    @Json(name = "html_url") val htmlUrl: String = "",
    @Json(name = "account") val account: GitHubOwnerDto? = null,
    @Json(name = "permissions") val permissions: Map<String, String> = emptyMap(),
)

@JsonClass(generateAdapter = true)
data class UserInstallationsResponse(
    @Json(name = "total_count") val totalCount: Int = 0,
    @Json(name = "installations") val installations: List<GitHubInstallationDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class InstallationRepositoriesResponse(
    @Json(name = "total_count") val totalCount: Int = 0,
    @Json(name = "repositories") val repositories: List<GitHubRepoDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class GitHubCommitHeadDto(
    @Json(name = "sha") val sha: String,
)
