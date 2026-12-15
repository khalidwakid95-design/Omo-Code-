package com.example.opencode

import com.example.runtime.IdeRuntime
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ModelOption(val id: String, val providerID: String, val name: String)
data class AgentOption(val id: String, val name: String)

data class OpenCodeUiState(
    val serverReady: Boolean = false,
    val models: List<ModelOption> = emptyList(),
    val agents: List<AgentOption> = emptyList(),
    val selectedModel: ModelOption? = null,
    val selectedAgent: AgentOption? = null,
    val loadingModels: Boolean = false,
    val error: String? = null
)

/**
 * Tiny client for the OpenCode v2 HTTP API exposed by `opencode serve`.
 *
 * Auth is HTTP Basic with username "opencode" and the password from
 * OPENCODE_SERVER_PASSWORD (see IdeRuntime.serverPassword).
 */
class OpenCodeClient(
    password: String,
    private val baseUrl: String = "http://127.0.0.1:${IdeRuntime.OPENCODE_PORT}"
) {
    private val auth = Credentials.basic("opencode", password)
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    val sseHttp: OkHttpClient = http.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    fun authHeader(): String = auth

    fun eventUrl(): String = "$baseUrl/api/event"

    private fun requestBuilder(path: String): Request.Builder =
        Request.Builder().url(baseUrl + path).header("Authorization", auth)

    private fun getJson(path: String): JSONObject {
        val req = requestBuilder(path).get().build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: ${body.take(300)}")
            return if (body.isBlank()) JSONObject() else JSONObject(body)
        }
    }

    private fun postJson(path: String, body: JSONObject): JSONObject {
        val req = requestBuilder(path)
            .post(body.toString().toRequestBody(jsonType))
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}: ${text.take(300)}")
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    fun ping(): Boolean = try {
        getJson("/api/info")
        true
    } catch (_: Exception) {
        false
    }

    fun createSession(
        title: String,
        directory: String,
        model: ModelOption?,
        agent: AgentOption?
    ): String {
        val body = JSONObject()
        body.put("title", title)
        body.put("location", JSONObject().put("directory", directory))
        if (model != null) {
            body.put("model", JSONObject().put("id", model.id).put("providerID", model.providerID))
        }
        if (agent != null) {
            body.put("agent", agent.id)
        }
        val resp = postJson("/api/session", body)
        return resp.getJSONObject("data").getString("id")
    }

    /** Returns messages newest-first from the server; caller should keep that in mind. */
    fun getMessages(sessionId: String): List<JSONObject> {
        val resp = getJson("/api/session/$sessionId/message?limit=100&order=desc")
        val arr = resp.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<JSONObject>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    fun prompt(sessionId: String, text: String): String {
        val resp = postJson("/api/session/$sessionId/prompt", JSONObject().put("text", text))
        return resp.optJSONObject("data")?.optString("id").orEmpty()
    }

    fun interrupt(sessionId: String) {
        postJson("/api/session/$sessionId/interrupt", JSONObject())
    }

    fun replyPermission(sessionId: String, requestId: String, decision: String = "once") {
        postJson(
            "/api/session/$sessionId/permission/$requestId/reply",
            JSONObject().put("decision", decision)
        )
    }

    fun listModels(): List<ModelOption> {
        val resp = getJson("/api/model")
        val arr = resp.optJSONArray("data") ?: JSONArray()
        val out = ArrayList<ModelOption>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val provider = o.optString("providerID")
            if (id.isNotEmpty() && provider.isNotEmpty()) {
                out.add(ModelOption(id, provider, o.optString("name").ifEmpty { id }))
            }
        }
        return out
    }

    fun listAgents(): List<AgentOption> {
        val resp = getJson("/api/agent")
        val arr = resp.optJSONArray("data") ?: JSONArray()
        val out = ArrayList<AgentOption>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optBoolean("hidden", false)) continue
            if (o.optString("mode") == "subagent") continue
            val id = o.optString("id")
            if (id.isNotEmpty()) out.add(AgentOption(id, o.optString("name").ifEmpty { id }))
        }
        return out
    }
}
