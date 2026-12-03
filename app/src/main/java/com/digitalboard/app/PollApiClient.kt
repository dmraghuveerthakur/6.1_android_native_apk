package com.digitalboard.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ActivePlanInfo(
    val planId: Int,
    val planName: String,
    val planCode: String,
    val maxPdfPages: Int?,
    val maxPollsPerMonth: Int?,
    val endsAt: String?
)

data class AuthState(
    val teacherId: Int,
    val teacherName: String,
    val mobile: String,
    val publicSlug: String,
    val hasActivePlan: Boolean,
    val plan: ActivePlanInfo?
)

data class PollOptionResult(val key: String, val label: String, val count: Int)

data class PollResultState(
    val id: Int,
    val title: String,
    val status: String,
    val endsAtMs: Long,
    val total: Int,
    val options: List<PollOptionResult>
)

class PollApiClient(context: Context) {
    companion object {
        const val DEFAULT_SERVER_URL = "https://rajweb.online/board/dbv14"
    }

    private val prefs = context.getSharedPreferences("digital_board_auth_v3", Context.MODE_PRIVATE)
    private val cookieStore = mutableMapOf<String, MutableList<Cookie>>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val list = cookieStore.getOrPut(url.host) { mutableListOf() }
                for (c in cookies) { list.removeAll { it.name == c.name }; list.add(c) }
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> = cookieStore[url.host] ?: emptyList()
        })
        .build()

    val baseUrl: String = DEFAULT_SERVER_URL
    var csrfToken: String = ""
    var authState: AuthState? = null
        private set

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    fun hasSavedCredentials(): Boolean =
        !prefs.getString("saved_mobile", "").isNullOrEmpty() && !prefs.getString("saved_pass", "").isNullOrEmpty()

    fun savedMobile(): String = prefs.getString("saved_mobile", "") ?: ""

    private fun saveCredentials(mobile: String, password: String) {
        prefs.edit().putString("saved_mobile", mobile).putString("saved_pass", password).apply()
    }

    fun clearSavedSession() {
        authState = null; csrfToken = ""; cookieStore.clear()
        prefs.edit().remove("saved_mobile").remove("saved_pass").apply()
    }

    private fun getDeviceId(): String {
        var id = prefs.getString("device_id", null)
        if (id.isNullOrEmpty()) { id = UUID.randomUUID().toString(); prefs.edit().putString("device_id", id).apply() }
        return id
    }

    private fun parseAuthResponse(json: JSONObject): AuthState {
        csrfToken = json.optString("csrf", "")
        val t = json.optJSONObject("teacher") ?: JSONObject()
        val p = json.optJSONObject("plan")
        val plan = if (p != null) {
            ActivePlanInfo(
                planId = p.optInt("plan_id"),
                planName = p.optString("plan_name", "Active Plan"),
                planCode = p.optString("plan_code", ""),
                maxPdfPages = if (p.isNull("max_pdf_pages")) null else p.optInt("max_pdf_pages"),
                maxPollsPerMonth = if (p.isNull("max_polls_per_month")) null else p.optInt("max_polls_per_month"),
                endsAt = if (p.isNull("ends_at")) null else p.optString("ends_at")
            )
        } else null
        val state = AuthState(
            teacherId = t.optInt("id"),
            teacherName = t.optString("name", "Teacher"),
            mobile = t.optString("mobile", ""),
            publicSlug = t.optString("public_slug", ""),
            hasActivePlan = json.optBoolean("has_active_plan", false) && plan != null,
            plan = plan
        )
        authState = state
        return state
    }

    suspend fun autoLoginIfSaved(): Result<AuthState>? {
        val m = prefs.getString("saved_mobile", "") ?: ""
        val p = prefs.getString("saved_pass", "") ?: ""
        if (m.isEmpty() || p.isEmpty()) return null
        return login(m, p)
    }

    suspend fun login(mobile: String, password: String): Result<AuthState> = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("mobile", mobile).put("password", password).toString().toRequestBody(jsonType)
            val req = Request.Builder().url("$baseUrl/api/mobile-auth.php?action=login").post(body).build()
            client.newCall(req).execute().use { res ->
                val json = JSONObject(res.body?.string() ?: "{}")
                if (!res.isSuccessful || !json.optBoolean("ok", false)) {
                    return@withContext Result.failure(Exception(json.optString("error", "Login failed")))
                }
                saveCredentials(mobile, password)
                Result.success(parseAuthResponse(json))
            }
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun register(name: String, mobile: String, email: String, password: String): Result<AuthState> = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("name", name).put("mobile", mobile).put("email", email).put("password", password).toString().toRequestBody(jsonType)
            val req = Request.Builder().url("$baseUrl/api/mobile-auth.php?action=register").post(body).build()
            client.newCall(req).execute().use { res ->
                val json = JSONObject(res.body?.string() ?: "{}")
                if (!res.isSuccessful || !json.optBoolean("ok", false)) {
                    return@withContext Result.failure(Exception(json.optString("error", "Registration failed")))
                }
                saveCredentials(mobile, password)
                Result.success(parseAuthResponse(json))
            }
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun refreshStatus(): Result<AuthState> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url("$baseUrl/api/mobile-auth.php?action=status").get().build()
            client.newCall(req).execute().use { res ->
                val json = JSONObject(res.body?.string() ?: "{}")
                if (res.isSuccessful && json.optBoolean("ok", false)) return@withContext Result.success(parseAuthResponse(json))
            }
            val auto = autoLoginIfSaved()
            if (auto != null) return@withContext auto
            Result.failure(Exception("Session expired. Please login again."))
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        try { client.newCall(Request.Builder().url("$baseUrl/api/mobile-auth.php?action=logout").get().build()).execute().close() } catch (_: Exception) {}
        clearSavedSession()
    }

    suspend fun logPdfUsage(fileName: String, pageCount: Int, sizeBytes: Long) = withContext(Dispatchers.IO) {
        try {
            if (csrfToken.isEmpty()) return@withContext
            val body = JSONObject().put("file_name", fileName).put("page_count", pageCount).put("file_size_bytes", sizeBytes).put("device_id", getDeviceId()).toString().toRequestBody(jsonType)
            client.newCall(Request.Builder().url("$baseUrl/api/usage.php").header("X-CSRF-Token", csrfToken).post(body).build()).execute().close()
        } catch (_: Exception) {}
    }

    suspend fun createPoll(durationSeconds: Int, optionCount: Int): Result<PollResultState> = withContext(Dispatchers.IO) {
        try {
            if (authState?.hasActivePlan != true) return@withContext Result.failure(Exception("An active plan is required to create polls."))
            val body = JSONObject().put("duration_seconds", durationSeconds).put("option_count", optionCount).toString().toRequestBody(jsonType)
            val req = Request.Builder().url("$baseUrl/api/poll.php?action=create").header("X-CSRF-Token", csrfToken).post(body).build()
            client.newCall(req).execute().use { res ->
                val json = JSONObject(res.body?.string() ?: "{}")
                if (!res.isSuccessful || !json.optBoolean("ok", false)) return@withContext Result.failure(Exception(json.optString("error", "Could not create poll")))
                val opts = mutableListOf<PollOptionResult>()
                val arr = json.optJSONArray("options")
                if (arr != null) for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); opts.add(PollOptionResult(o.optString("key"), o.optString("label"), 0)) }
                Result.success(PollResultState(json.optInt("poll_id"), json.optString("title", "Class Poll"), "active", json.optLong("ends_at_ms", System.currentTimeMillis() + durationSeconds * 1000L), 0, opts))
            }
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun fetchResults(): Result<PollResultState?> = withContext(Dispatchers.IO) {
        try {
            if (authState == null) return@withContext Result.success(null)
            val req = Request.Builder().url("$baseUrl/api/poll.php?action=results").get().build()
            client.newCall(req).execute().use { res ->
                val json = JSONObject(res.body?.string() ?: "{}")
                if (!res.isSuccessful || !json.optBoolean("ok", false)) return@withContext Result.failure(Exception(json.optString("error", "Failed to load results")))
                val p = json.optJSONObject("poll") ?: return@withContext Result.success(null)
                val counts = p.optJSONObject("counts") ?: JSONObject()
                val arr = p.optJSONArray("options")
                val opts = mutableListOf<PollOptionResult>()
                if (arr != null) for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); val k = o.optString("key"); opts.add(PollOptionResult(k, o.optString("label"), counts.optInt(k, 0))) }
                Result.success(PollResultState(p.optInt("id"), p.optString("title", "Poll Analysis"), p.optString("status", "closed"), p.optLong("ends_at_ms", 0L), p.optInt("total", 0), opts))
            }
        } catch (e: Exception) { Result.failure(e) }
    }
}
