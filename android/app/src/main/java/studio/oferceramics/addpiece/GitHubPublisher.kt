package studio.oferceramics.addpiece

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

class PublishException(message: String) : Exception(message)

/**
 * Publishes a piece as a single commit on the site's GitHub repository, using
 * GitHub's REST API. That push starts the "Sync shop" GitHub Action (photo
 * shrinking, Stripe Buy link) and Cloudflare's redeploy, exactly like a Pages
 * CMS save does.
 *
 * The token should be a fine-grained token limited to this one repository with
 * only "Contents: Read and write".
 */
class GitHubPublisher(
    private val token: String,
    repo: String,                                  // "owner/name"
    private val branch: String = "main",
    private val apiBase: String = "https://api.github.com",
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build(),
) {
    private val repo = repo.trim().removePrefix("https://github.com/").trim('/')

    /** Checks the token can push to the repository. Returns a short status line. */
    fun check(): String {
        val r = call("GET", "/repos/$repo") as JSONObject
        val canPush = r.optJSONObject("permissions")?.optBoolean("push") ?: false
        if (!canPush) throw PublishException("The token can read $repo but can't write to it. Give it \"Contents: Read and write\".")
        call("GET", "/repos/$repo/git/ref/heads/$branch")
        return "Connected to $repo ($branch)."
    }

    /** First "<date>-<name>" slug not already used by a piece file in the repository. */
    fun uniqueSlug(base: String): String {
        val dir = callOrNull("GET", "/repos/$repo/contents/${PieceWriter.PIECES_DIR}?ref=$branch")
        val taken = mutableSetOf<String>()
        if (dir != null) {
            val arr = dir as JSONArray
            for (i in 0 until arr.length()) taken += arr.getJSONObject(i).optString("name").removeSuffix(".md")
        }
        if (base !in taken) return base
        var n = 2
        while ("$base-$n" in taken) n++
        return "$base-$n"
    }

    /**
     * Commits the piece file and photos together. Returns the commit's web URL.
     * Retries if someone else (e.g. the hourly sync bot) pushed in the meantime.
     */
    fun publish(files: Map<String, ByteArray>, message: String, onProgress: (String) -> Unit = {}): String {
        val blobs = files.entries.mapIndexed { i, (path, bytes) ->
            onProgress("Uploading ${i + 1} of ${files.size}…")
            val blob = call("POST", "/repos/$repo/git/blobs", JSONObject()
                .put("content", Base64.getEncoder().encodeToString(bytes))
                .put("encoding", "base64")) as JSONObject
            path to blob.getString("sha")
        }
        onProgress("Saving to GitHub…")
        repeat(3) { attempt ->
            val head = (call("GET", "/repos/$repo/git/ref/heads/$branch") as JSONObject)
                .getJSONObject("object").getString("sha")
            val baseTree = (call("GET", "/repos/$repo/git/commits/$head") as JSONObject)
                .getJSONObject("tree").getString("sha")
            val entries = JSONArray()
            blobs.forEach { (path, sha) ->
                entries.put(JSONObject().put("path", path).put("mode", "100644").put("type", "blob").put("sha", sha))
            }
            val tree = (call("POST", "/repos/$repo/git/trees",
                JSONObject().put("base_tree", baseTree).put("tree", entries)) as JSONObject).getString("sha")
            val commit = call("POST", "/repos/$repo/git/commits", JSONObject()
                .put("message", message)
                .put("tree", tree)
                .put("parents", JSONArray().put(head))) as JSONObject
            val moved = callOrNull("PATCH", "/repos/$repo/git/refs/heads/$branch",
                JSONObject().put("sha", commit.getString("sha")).put("force", false), conflictIsNull = true)
            if (moved != null) return commit.optString("html_url", "https://github.com/$repo/commit/${commit.getString("sha")}")
            onProgress("Someone else just saved; trying again (${attempt + 2} of 3)…")
        }
        throw PublishException("GitHub kept changing while saving. Please tap Publish again.")
    }

    private fun call(method: String, path: String, body: JSONObject? = null): Any =
        callOrNull(method, path, body) ?: throw PublishException("Not found on GitHub: $path. Check the repository name and branch in Settings.")

    /** Returns null for 404 (or 409/422 when [conflictIsNull]). */
    private fun callOrNull(method: String, path: String, body: JSONObject? = null, conflictIsNull: Boolean = false): Any? {
        val req = Request.Builder()
            .url(apiBase.trimEnd('/') + path)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "ofer-ceramics-add-piece")
            .method(method, body?.toString()?.toRequestBody("application/json".toMediaType()))
            .build()
        val res = try { http.newCall(req).execute() } catch (e: java.io.IOException) {
            throw PublishException("Couldn't reach GitHub. Check the phone's internet connection.")
        }
        res.use {
            val text = it.body?.string().orEmpty()
            when {
                it.isSuccessful -> return if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text.ifEmpty { "{}" })
                it.code == 404 -> return null
                conflictIsNull && (it.code == 409 || it.code == 422) -> return null
                it.code == 401 -> throw PublishException("GitHub rejected the token (it may have expired). Make a new one and paste it in Settings.")
                it.code == 403 -> throw PublishException("GitHub refused: the token needs \"Contents: Read and write\" on $repo.")
                else -> throw PublishException("GitHub error ${it.code}: ${runCatching { JSONObject(text).optString("message") }.getOrDefault(text.take(200))}")
            }
        }
    }
}
