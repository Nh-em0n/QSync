package com.qsync.app

import android.util.Base64
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class GitHubUser(
    val login: String = "",
    val name: String? = null,
    val message: String? = null
)

data class GitHubRepo(
    val name: String = "",
    val full_name: String = "",
    val default_branch: String = "main",
    val private: Boolean = false,
    val owner: GitHubOwner? = null,
    val message: String? = null
)

data class GitHubOwner(val login: String = "")

data class GitHubContentResponse(
    val content: GitHubContent? = null,
    val sha: String? = null,
    val message: String? = null
)

data class GitHubContent(val sha: String? = null, val path: String? = null)

data class CreateRepoRequest(
    val name: String,
    val description: String = "QSync file backup",
    val private: Boolean = true,
    val auto_init: Boolean = true
)

data class PutContentRequest(
    val message: String,
    val content: String,
    val branch: String,
    val sha: String? = null
)

class GitHubClient(private val token: String) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val json = "application/json; charset=utf-8".toMediaType()

    private fun authBuilder(url: String): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "QSync-Android")
    }

    @Throws(IOException::class)
    fun getUser(): GitHubUser {
        val req = authBuilder("https://api.github.com/user").get().build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException(parseError(body, "Auth failed (${resp.code})"))
            }
            return moshi.adapter(GitHubUser::class.java).fromJson(body)
                ?: throw IOException("Invalid user response")
        }
    }

    @Throws(IOException::class)
    fun listRepos(): List<GitHubRepo> {
        val result = mutableListOf<GitHubRepo>()
        var page = 1
        val adapter = moshi.adapter(Array<GitHubRepo>::class.java)
        while (page <= 5) { // cap pages
            val req = authBuilder("https://api.github.com/user/repos?per_page=100&page=$page&sort=updated")
                .get().build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException(parseError(body, "Failed to list repos (${resp.code})"))
                }
                val repos = adapter.fromJson(body)?.toList().orEmpty()
                result.addAll(repos)
                if (repos.size < 100) return result
            }
            page++
        }
        return result
    }

    @Throws(IOException::class)
    fun createRepo(name: String, isPrivate: Boolean): GitHubRepo {
        val payload = moshi.adapter(CreateRepoRequest::class.java)
            .toJson(CreateRepoRequest(name = name, private = isPrivate, auto_init = true))
        val req = authBuilder("https://api.github.com/user/repos")
            .post(payload.toRequestBody(json))
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException(parseError(body, "Failed to create repo (${resp.code})"))
            }
            return moshi.adapter(GitHubRepo::class.java).fromJson(body)
                ?: throw IOException("Invalid repo response")
        }
    }

    @Throws(IOException::class)
    fun getRepo(owner: String, repo: String): GitHubRepo {
        val req = authBuilder("https://api.github.com/repos/${enc(owner)}/${enc(repo)}").get().build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException(parseError(body, "Repo not found (${resp.code})"))
            }
            return moshi.adapter(GitHubRepo::class.java).fromJson(body)
                ?: throw IOException("Invalid repo response")
        }
    }

    /**
     * Uploads or updates a file. Returns the content SHA on success.
     * @param remotePath path inside repo, e.g. "Pictures/foo.jpg"
     */
    @Throws(IOException::class)
    fun uploadFile(
        owner: String,
        repo: String,
        branch: String,
        remotePath: String,
        localFile: File,
        commitMessage: String
    ): String {
        val existingSha = getFileSha(owner, repo, remotePath, branch)
        val bytes = localFile.readBytes()
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val payload = moshi.adapter(PutContentRequest::class.java).toJson(
            PutContentRequest(
                message = commitMessage,
                content = b64,
                branch = branch,
                sha = existingSha
            )
        )
        val url = "https://api.github.com/repos/${enc(owner)}/${enc(repo)}/contents/${encodePath(remotePath)}"
        val req = authBuilder(url).put(payload.toRequestBody(json)).build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException(parseError(body, "Upload failed (${resp.code}) for $remotePath"))
            }
            val parsed = moshi.adapter(GitHubContentResponse::class.java).fromJson(body)
            return parsed?.content?.sha ?: parsed?.sha ?: ""
        }
    }

    private fun getFileSha(owner: String, repo: String, remotePath: String, branch: String): String? {
        val url = "https://api.github.com/repos/${enc(owner)}/${enc(repo)}/contents/${encodePath(remotePath)}?ref=${enc(branch)}"
        val req = authBuilder(url).get().build()
        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                moshi.adapter(GitHubContentResponse::class.java).fromJson(body)?.sha
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseError(body: String, fallback: String): String {
        return try {
            // GitHub error shape: {"message": "...", ...}
            val mapAdapter = moshi.adapter(Map::class.java)
            val map = mapAdapter.fromJson(body)
            (map?.get("message") as? String)?.let { "$fallback: $it" } ?: fallback
        } catch (_: Exception) {
            if (body.isNotBlank()) "$fallback: ${body.take(200)}" else fallback
        }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun encodePath(path: String): String {
        // Encode each segment but keep slashes
        return path.split("/").joinToString("/") { enc(it).replace("+", "%20") }
    }
}
