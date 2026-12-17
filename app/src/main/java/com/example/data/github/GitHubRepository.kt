package com.example.data.github

import com.example.data.prefs.AuthMethod
import com.example.data.prefs.ObsyncPreferences
import com.example.telemetry.TelemetryClient
import com.squareup.moshi.Moshi
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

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

sealed class RepoValidationResult {
    data class Valid(
        val repo: GitHubRepoDto,
        val canPush: Boolean,
        val isEmptyRepo: Boolean,
    ) : RepoValidationResult()

    data object Unauthorized : RepoValidationResult()
    data class Invalid(val message: String) : RepoValidationResult()
}

interface GitHubRepository {
    suspend fun completeFirebaseOAuthSignIn(
        token: String,
        firebaseUid: String,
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
    private val preferences: ObsyncPreferences,
    private val telemetryClient: TelemetryClient? = null,
) : GitHubRepository {
    private val moshi = Moshi.Builder().build()

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .addInterceptor(
            HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
                redactHeader("Authorization")
            },
        )
        .build()

    private val restApi: GitHubRestApi = Retrofit.Builder()
        .baseUrl("https://api.github.com/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(GitHubRestApi::class.java)

    override suspend fun completeFirebaseOAuthSignIn(
        token: String,
        firebaseUid: String,
        fallbackEmail: String?,
        fallbackName: String?,
        fallbackAvatar: String?,
    ): Result<GitHubUserDto> = signInWithToken(
        token = token,
        method = AuthMethod.FIREBASE_GITHUB,
        firebaseUid = firebaseUid,
        fallbackEmail = fallbackEmail,
        fallbackName = fallbackName,
        fallbackAvatar = fallbackAvatar,
    )

    override suspend fun signInWithPat(token: String): Result<GitHubUserDto> {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            return Result.failure(IllegalArgumentException("Personal Access Token cannot be empty."))
        }
        return signInWithToken(
            token = cleanToken,
            method = AuthMethod.PAT,
            firebaseUid = "",
            fallbackEmail = null,
            fallbackName = null,
            fallbackAvatar = null,
        )
    }

    private suspend fun signInWithToken(
        token: String,
        method: AuthMethod,
        firebaseUid: String,
        fallbackEmail: String?,
        fallbackName: String?,
        fallbackAvatar: String?,
    ): Result<GitHubUserDto> = runCatching {
        val response = restApi.getAuthenticatedUser("Bearer $token")
        if (response.code() == 401) {
            throw GitHubUnauthorizedException("GitHub rejected the access token (401 Unauthorized).")
        }
        if (!response.isSuccessful) {
            throw IllegalStateException("GitHub user request failed (HTTP ${response.code()}).")
        }
        val user = response.body()
            ?: throw IllegalStateException("GitHub returned an empty user profile.")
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
            firebaseUid = firebaseUid,
            username = user.login,
            displayName = resolvedDisplayName,
            email = resolvedEmail,
            avatarUrl = resolvedAvatar,
        )
        if (!saved) {
            throw IllegalStateException(
                "GitHub token could not be securely stored (device Keystore unavailable).",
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
                        return AuthorizedReposResult.Error("Failed loading repositories (HTTP ${response.code()}).")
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
                    "Unable to verify repository permissions (HTTP ${instResponse.code()}).",
                )
            }
            if (!instResponse.isSuccessful) {
                return AuthorizedReposResult.Error("Failed checking GitHub repository access (HTTP ${instResponse.code()}).")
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
                            "Failed loading authorized repository (HTTP ${reposResp.code()}).",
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
            AuthorizedReposResult.Error(err.localizedMessage ?: "Failed loading authorized GitHub repository.")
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
                    "Repository ${repo.fullName} is not granted to this GitHub App installation (HTTP ${repoResponse.code()}).",
                )
            }
            if (!repoResponse.isSuccessful) {
                return RepoValidationResult.Invalid("GitHub validation failed (HTTP ${repoResponse.code()}).")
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
                return RepoValidationResult.Invalid("Your GitHub App installation does not have read access to ${verifiedRepo.fullName}.")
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
                    "Could not verify branch '$branch' on ${verifiedRepo.fullName} (HTTP ${headResponse.code()}).",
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
            RepoValidationResult.Invalid(err.localizedMessage ?: "Failed validating repository.")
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
