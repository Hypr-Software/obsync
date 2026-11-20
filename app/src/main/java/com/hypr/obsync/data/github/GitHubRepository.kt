package com.hypr.obsync.data.github

import android.content.Context
import com.hypr.obsync.BuildConfig
import com.hypr.obsync.R
import com.hypr.obsync.data.ObsyncNetworkDefaults
import com.hypr.obsync.data.prefs.AuthMethod
import com.hypr.obsync.data.prefs.ObsyncPreferences
import com.hypr.obsync.telemetry.TelemetryClient
import com.squareup.moshi.Moshi
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

class GitHubUnauthorizedException(message: String) : Exception(message)

sealed class RemoteCommitCheckResult {
    data object NotModified : RemoteCommitCheckResult()
    data class NewCommit(val sha: String, val etag: String) : RemoteCommitCheckResult()
    data object Unauthorized : RemoteCommitCheckResult()
    data class Error(val message: String) : RemoteCommitCheckResult()
}

sealed class AuthorizedReposResult {
    data class GitHubAppAuthorized(
        val repos: List<GitHubRepoDto>,
        val appSlug: String,
        val manageUrl: String,
        val repositorySelection: String,
        val contentsPermission: String,
    ) : AuthorizedReposResult()

    data class NeedsGitHubAppInstallation(
        val appSlug: String = "",
        val manageUrl: String = "",
    ) : AuthorizedReposResult()

    data class PatAuthorized(val repos: List<GitHubRepoDto>) : AuthorizedReposResult()

    data class OAuthAppMisconfigured(val message: String) : AuthorizedReposResult()

    data object Unauthorized : AuthorizedReposResult()

    data class Error(val message: String) : AuthorizedReposResult()
}

enum class RepoValidationIssue {
    AUTH_REFRESH,
    GITHUB_ACCESS,
    NONE,
}

sealed class RepoValidationResult {
    data class Valid(
        val repo: GitHubRepoDto,
        val canPush: Boolean,
        val isEmptyRepo: Boolean,
    ) : RepoValidationResult()

    data object Unauthorized : RepoValidationResult()
    data class Invalid(
        val message: String,
        val issue: RepoValidationIssue = RepoValidationIssue.NONE,
    ) : RepoValidationResult()
}

interface GitHubRepository {
    suspend fun completeOAuthSignIn(
        token: String,
        refreshToken: String,
        expiresInSeconds: Long,
        fallbackEmail: String?,
        fallbackName: String?,
        fallbackAvatar: String?,
    ): Result<GitHubUserDto>

    suspend fun signInWithPat(token: String): Result<GitHubUserDto>

    suspend fun fetchAuthorizedRepositories(
        token: String,
        authMethod: AuthMethod,
    ): AuthorizedReposResult

    suspend fun validateRepository(
        token: String,
        repo: GitHubRepoDto,
        installationContentsPerm: String = "",
    ): RepoValidationResult

    suspend fun checkRemoteHeadCommit(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        cachedEtag: String,
    ): RemoteCommitCheckResult

    suspend fun signOut()
}

class DefaultGitHubRepository(
    private val context: Context,
    private val preferences: ObsyncPreferences,
    private val telemetryClient: TelemetryClient? = null,
    private val moshi: Moshi = ObsyncNetworkDefaults.moshi,
    baseHttpClient: OkHttpClient = ObsyncNetworkDefaults.okHttpClient,
) : GitHubRepository {
    private val okHttpClient = HttpLoggingFactory.applyDebugLogging(baseHttpClient.newBuilder()).build()

    private val restApi: GitHubRestApi = Retrofit.Builder()
        .baseUrl("https://api.github.com/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(GitHubRestApi::class.java)

    override suspend fun completeOAuthSignIn(
        token: String,
        refreshToken: String,
        expiresInSeconds: Long,
        fallbackEmail: String?,
        fallbackName: String?,
        fallbackAvatar: String?,
    ): Result<GitHubUserDto> = signInWithToken(
        token = token,
        method = AuthMethod.OAUTH,
        refreshToken = refreshToken,
        tokenExpiresAt = if (expiresInSeconds > 0) System.currentTimeMillis() + expiresInSeconds * 1000L else 0L,
        fallbackEmail = fallbackEmail,
        fallbackName = fallbackName,
        fallbackAvatar = fallbackAvatar,
    )

    override suspend fun signInWithPat(token: String): Result<GitHubUserDto> {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            return Result.failure(IllegalArgumentException(context.getString(R.string.error_pat_empty)))
        }
        return signInWithToken(
            token = cleanToken,
            method = AuthMethod.PAT,
            refreshToken = "",
            tokenExpiresAt = 0L,
            fallbackEmail = null,
            fallbackName = null,
            fallbackAvatar = null,
        )
    }

    private suspend fun signInWithToken(
        token: String,
        method: AuthMethod,
        refreshToken: String,
        tokenExpiresAt: Long,
        fallbackEmail: String?,
        fallbackName: String?,
        fallbackAvatar: String?,
    ): Result<GitHubUserDto> = runCatching {
        val response = restApi.getAuthenticatedUser("Bearer $token")
        if (response.code() == 401) {
            throw GitHubUnauthorizedException(context.getString(R.string.error_token_rejected_401))
        }
        if (!response.isSuccessful) {
            throw IllegalStateException(context.getString(R.string.error_user_request_http, response.code()))
        }
        val user = response.body()
            ?: throw IllegalStateException(context.getString(R.string.error_user_profile_empty))
        val resolvedEmail = user.email?.takeIf { it.isNotBlank() }
            ?: fallbackEmail?.takeIf { it.isNotBlank() }
            ?: "${user.login}@users.noreply.github.com"
        val resolvedDisplayName = user.name?.takeIf { it.isNotBlank() }
            ?: fallbackName?.takeIf { it.isNotBlank() }
            ?: user.login
        val resolvedAvatar = user.avatarUrl?.takeIf { it.isNotBlank() }
            ?: fallbackAvatar.orEmpty()

        val saved = preferences.saveGitHubAuth(
            token = token,
            method = method,
            username = user.login,
            displayName = resolvedDisplayName,
            email = resolvedEmail,
            avatarUrl = resolvedAvatar,
            refreshToken = refreshToken,
            tokenExpiresAt = tokenExpiresAt,
        )
        if (!saved) {
            throw IllegalStateException(
                context.getString(R.string.error_token_store_keystore),
            )
        }
        user
    }.onFailure { err ->
        telemetryClient?.recordError(
            eventType = "github_api_error",
            message = err.localizedMessage ?: "GitHub user sign-in request failed",
            throwable = err,
            context = mapOf(
                "endpoint" to "getAuthenticatedUser",
                "auth_method" to method.name,
            ),
            explicitSecrets = listOf(token),
        )
    }

    /**
     * Fetches ONLY the repository/repositories authorized on GitHub for this app installation,
     * always verifying via GET /user/installations and GET /user/installations/{id}/repositories.
     */
    override suspend fun fetchAuthorizedRepositories(
        token: String,
        authMethod: AuthMethod,
    ): AuthorizedReposResult {
        return runCatching {
            if (authMethod == AuthMethod.PAT) {
                val allRepos = mutableListOf<GitHubRepoDto>()
                var page = 1
                while (page <= 3) {
                    val response = restApi.getUserRepositories(
                        bearerToken = "Bearer $token",
                        page = page,
                        perPage = 100,
                    )
                    if (response.code() == 401) return AuthorizedReposResult.Unauthorized
                    if (!response.isSuccessful) {
                        return AuthorizedReposResult.Error(context.getString(R.string.error_load_repos_http, response.code()))
                    }
                    val batch = response.body().orEmpty()
                    allRepos += batch
                    if (batch.size < 100) break
                    page++
                }
                return AuthorizedReposResult.PatAuthorized(allRepos)
            }

            val instResponse = restApi.getUserInstallations("Bearer $token")
            when (instResponse.code()) {
                401 -> return AuthorizedReposResult.Unauthorized

                403, 404 -> return AuthorizedReposResult.OAuthAppMisconfigured(
                    context.getString(R.string.error_verify_permissions_http, instResponse.code()),
                )
            }
            if (!instResponse.isSuccessful) {
                return AuthorizedReposResult.Error(context.getString(R.string.error_check_repo_access_http, instResponse.code()))
            }

            val installations = instResponse.body()?.installations.orEmpty()
            if (installations.isEmpty()) {
                return AuthorizedReposResult.NeedsGitHubAppInstallation()
            }

            val primary = installations.first()
            preferences.saveGitHubInstallationMetadata(
                appSlug = primary.appSlug,
                manageUrl = primary.htmlUrl,
            )

            val repoMap = LinkedHashMap<Long, GitHubRepoDto>()
            for (installation in installations) {
                var page = 1
                while (page <= 3) {
                    val reposResp = restApi.getInstallationRepositories(
                        bearerToken = "Bearer $token",
                        installationId = installation.id,
                        page = page,
                        perPage = 100,
                    )
                    if (reposResp.code() == 401) return AuthorizedReposResult.Unauthorized
                    if (!reposResp.isSuccessful) {
                        return AuthorizedReposResult.Error(
                            context.getString(R.string.error_load_authorized_repo_http, reposResp.code()),
                        )
                    }
                    val batch = reposResp.body()?.repositories.orEmpty()
                    batch.forEach { repoMap[it.id] = it }
                    if (batch.size < 100) break
                    page++
                }
            }

            val repos = repoMap.values.toList()
            if (repos.isEmpty()) {
                return AuthorizedReposResult.NeedsGitHubAppInstallation(
                    appSlug = primary.appSlug,
                    manageUrl = primary.htmlUrl,
                )
            }

            AuthorizedReposResult.GitHubAppAuthorized(
                repos = repos,
                appSlug = primary.appSlug,
                manageUrl = primary.htmlUrl,
                repositorySelection = primary.repositorySelection,
                contentsPermission = primary.permissions["contents"].orEmpty(),
            )
        }.getOrElse { err ->
            telemetryClient?.recordError(
                eventType = "github_api_error",
                message = err.localizedMessage ?: "Failed loading authorized GitHub repository.",
                throwable = err,
                context = mapOf(
                    "endpoint" to "fetchAuthorizedRepositories",
                    "auth_method" to authMethod.name,
                ),
                explicitSecrets = listOf(token),
            )
            AuthorizedReposResult.Error(err.localizedMessage ?: context.getString(R.string.error_load_authorized_repos_failed))
        }
    }

    override suspend fun validateRepository(
        token: String,
        repo: GitHubRepoDto,
        installationContentsPerm: String,
    ): RepoValidationResult {
        return runCatching {
            val repoResponse = restApi.getRepository(
                bearerToken = "Bearer $token",
                owner = repo.owner.login,
                repo = repo.name,
            )
            when (repoResponse.code()) {
                401 -> return RepoValidationResult.Unauthorized

                403, 404 -> return RepoValidationResult.Invalid(
                    message = context.getString(R.string.error_repo_not_granted_http, repo.fullName, repoResponse.code()),
                    issue = RepoValidationIssue.GITHUB_ACCESS,
                )
            }
            if (!repoResponse.isSuccessful) {
                return RepoValidationResult.Invalid(context.getString(R.string.error_repo_validation_http, repoResponse.code()))
            }

            val verifiedRepo = repoResponse.body() ?: repo
            val branch = verifiedRepo.defaultBranch.ifBlank { "main" }
            val canPull = verifiedRepo.permissions?.pull ?: true
            val canPush = when {
                installationContentsPerm.equals("read", ignoreCase = true) -> false

                installationContentsPerm.equals("write", ignoreCase = true) ->
                    verifiedRepo.permissions?.push ?: true

                else -> verifiedRepo.permissions?.push ?: true
            }

            if (!canPull) {
                return RepoValidationResult.Invalid(
                    message = context.getString(R.string.error_repo_no_read_access, verifiedRepo.fullName),
                    issue = RepoValidationIssue.GITHUB_ACCESS,
                )
            }

            val headResponse = restApi.getBranchHeadCommit(
                bearerToken = "Bearer $token",
                owner = verifiedRepo.owner.login,
                repo = verifiedRepo.name,
                branch = branch,
            )
            when (headResponse.code()) {
                401 -> RepoValidationResult.Unauthorized

                409 -> RepoValidationResult.Valid(
                    repo = verifiedRepo,
                    canPush = canPush,
                    isEmptyRepo = true,
                )

                in 200..299 -> RepoValidationResult.Valid(
                    repo = verifiedRepo,
                    canPush = canPush,
                    isEmptyRepo = false,
                )

                else -> RepoValidationResult.Invalid(
                    message = context.getString(
                        R.string.error_repo_branch_check_http,
                        branch,
                        verifiedRepo.fullName,
                        headResponse.code(),
                    ),
                    issue = if (headResponse.code() == 403 || headResponse.code() == 404) {
                        RepoValidationIssue.GITHUB_ACCESS
                    } else {
                        RepoValidationIssue.NONE
                    },
                )
            }
        }.getOrElse { err ->
            telemetryClient?.recordError(
                eventType = "github_api_error",
                message = err.localizedMessage ?: "Failed validating repository.",
                throwable = err,
                context = mapOf("endpoint" to "validateRepository"),
                explicitSecrets = listOf(token),
            )
            RepoValidationResult.Invalid(err.localizedMessage ?: context.getString(R.string.error_validation_failed))
        }
    }

    override suspend fun checkRemoteHeadCommit(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        cachedEtag: String,
    ): RemoteCommitCheckResult = runCatching {
        val response = restApi.getBranchHeadCommit(
            bearerToken = "Bearer $token",
            owner = owner,
            repo = repo,
            branch = branch,
            ifNoneMatch = cachedEtag.takeIf { it.isNotBlank() },
        )
        when (response.code()) {
            304 -> RemoteCommitCheckResult.NotModified

            401 -> RemoteCommitCheckResult.Unauthorized

            in 200..299 -> {
                val sha = response.body()?.sha.orEmpty()
                val etag = response.headers()["ETag"].orEmpty()
                RemoteCommitCheckResult.NewCommit(sha = sha, etag = etag)
            }

            else -> RemoteCommitCheckResult.Error("GitHub HTTP ${response.code()}")
        }
    }.getOrElse { err ->
        telemetryClient?.recordError(
            eventType = "github_api_error",
            message = err.localizedMessage ?: "Failed checking GitHub updates",
            throwable = err,
            context = mapOf("endpoint" to "getBranchHeadCommit"),
            explicitSecrets = listOf(token),
        )
        RemoteCommitCheckResult.Error(err.localizedMessage ?: "Failed checking GitHub updates")
    }

    override suspend fun signOut() {
        preferences.clearGitHubAuth()
    }
}
