package com.example.opencode

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.runtime.IdeRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import org.json.JSONObject

data class UiMessage(
    val id: String,
    val role: String,
    val text: String,
    val reasoning: String = "",
    val tools: List<String> = emptyList(),
    val error: String? = null
)

data class ChatUiState(
    val serverReady: Boolean = false,
    val sessionId: String? = null,
    val messages: List<UiMessage> = emptyList(),
    val input: String = "",
    val busy: Boolean = false,
    val statusLine: String = "",
    val models: List<ModelOption> = emptyList(),
    val agents: List<AgentOption> = emptyList(),
    val selectedModel: ModelOption? = null,
    val selectedAgent: AgentOption? = null,
    val error: String? = null
)

class OpenCodeChatViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("opencode_chat", Context.MODE_PRIVATE)
    private val client: OpenCodeClient

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private val streamingText = HashMap<String, StringBuilder>()
    private val streamingReasoning = HashMap<String, StringBuilder>()

    private var eventCall: Call? = null
    private var eventJob: Job? = null
    private var pingJob: Job? = null

    init {
        IdeRuntime.init(app)
        client = OpenCodeClient(IdeRuntime.serverPassword)
        _state.update { it.copy(sessionId = prefs.getString("session_id", null)) }

        viewModelScope.launch {
            IdeRuntime.state.collect { rt ->
                val ready = rt.openCodeRunning && !rt.starting
                if (ready && !_state.value.serverReady) {
                    connectToServer()
                } else if (!ready && _state.value.serverReady) {
                    disconnectFromServer()
                }
            }
        }
    }

    private fun disconnectFromServer() {
        try {
            eventCall?.cancel()
        } catch (_: Exception) {
        }
        eventCall = null
        eventJob?.cancel()
        eventJob = null
        pingJob?.cancel()
        pingJob = null
        _state.update { it.copy(serverReady = false, busy = false, statusLine = "") }
    }

    fun updateInput(text: String) {
        _state.update { it.copy(input = text) }
    }

    fun selectModel(model: ModelOption?) {
        _state.update { it.copy(selectedModel = model) }
        prefs.edit()
            .putString("model_id", model?.id)
            .putString("model_provider", model?.providerID)
            .apply()
    }

    fun selectAgent(agent: AgentOption?) {
        _state.update { it.copy(selectedAgent = agent) }
        prefs.edit().putString("agent_id", agent?.id).apply()
    }

    fun newChat() {
        prefs.edit().remove("session_id").apply()
        streamingText.clear()
        streamingReasoning.clear()
        _state.update {
            it.copy(
                sessionId = null,
                messages = emptyList(),
                busy = false,
                statusLine = "",
                error = null
            )
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun send() {
        val text = _state.value.input.trim()
        if (text.isEmpty()) return
        if (!_state.value.serverReady) {
            _state.update {
                it.copy(error = "OpenCode server band hai — Setup se servers start karein")
            }
            return
        }
        _state.update { it.copy(input = "", error = null, busy = true, statusLine = "Sending…") }

        viewModelScope.launch {
            try {
                val existing = _state.value.sessionId
                val sid = if (existing != null) {
                    existing
                } else {
                    val created = withContext(Dispatchers.IO) {
                        client.createSession(
                            title = text.take(40),
                            directory = IdeRuntime.WORKSPACE_GUEST,
                            model = _state.value.selectedModel,
                            agent = _state.value.selectedAgent
                        )
                    }
                    prefs.edit().putString("session_id", created).apply()
                    _state.update { it.copy(sessionId = created) }
                    created
                }

                val messageId = withContext(Dispatchers.IO) { client.prompt(sid, text) }
                val optimisticId = messageId.ifEmpty { "local-${System.currentTimeMillis()}" }
                _state.update { st ->
                    if (st.messages.any { it.id == optimisticId }) {
                        st.copy(statusLine = "Thinking…")
                    } else {
                        st.copy(
                            messages = st.messages + UiMessage(optimisticId, "user", text),
                            statusLine = "Thinking…"
                        )
                    }
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(busy = false, statusLine = "", error = e.message ?: "Send failed")
                }
            }
        }
    }

    fun stop() {
        val sid = _state.value.sessionId ?: return
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { client.interrupt(sid) } }
            _state.update { it.copy(busy = false, statusLine = "") }
        }
    }

    override fun onCleared() {
        try {
            eventCall?.cancel()
        } catch (_: Exception) {
        }
        eventJob?.cancel()
        pingJob?.cancel()
        super.onCleared()
    }

    // ---------------------------------------------------------------- server

    private fun connectToServer() {
        if (pingJob?.isActive == true) return
        pingJob = viewModelScope.launch {
            var ok = false
            withContext(Dispatchers.IO) {
                ok = client.ping()
                var attempts = 0
                while (!ok && attempts < 30 && isActive) {
                    delay(500)
                    ok = client.ping()
                    attempts++
                }
            }
            if (!ok) return@launch

            // /api/info can answer before providers/models finish booting on a cold start,
            // so retry briefly until the model list is populated.
            var models = emptyList<ModelOption>()
            var modelAttempts = 0
            while (isActive && modelAttempts < 15) {
                models = withContext(Dispatchers.IO) {
                    runCatching { client.listModels() }.getOrDefault(emptyList())
                }
                if (models.isNotEmpty()) break
                modelAttempts++
                delay(1000)
            }
            val agents = withContext(Dispatchers.IO) {
                runCatching { client.listAgents() }.getOrDefault(emptyList())
            }

            val savedModelId = prefs.getString("model_id", null)
            val savedModelProvider = prefs.getString("model_provider", null)
            val savedAgentId = prefs.getString("agent_id", null)
            val model = models.find { it.id == savedModelId && it.providerID == savedModelProvider }
            val agent = agents.find { it.id == savedAgentId }

            _state.update {
                it.copy(
                    serverReady = true,
                    models = models,
                    agents = agents,
                    selectedModel = model,
                    selectedAgent = agent,
                    error = null
                )
            }
            startEventLoop()
            if (_state.value.sessionId != null) scheduleRefresh(100)
        }
    }

    private fun startEventLoop() {
        if (eventJob?.isActive == true) return
        eventJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    val request = Request.Builder()
                        .url(client.eventUrl())
                        .header("Authorization", client.authHeader())
                        .build()
                    val call = client.sseHttp.newCall(request)
                    eventCall = call
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) throw IllegalStateException("SSE HTTP ${resp.code}")
                        val source = resp.body?.source() ?: throw IllegalStateException("SSE empty body")
                        while (isActive && !source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            if (line.startsWith("data:")) {
                                val json = try {
                                    JSONObject(line.removePrefix("data:").trim())
                                } catch (_: Exception) {
                                    null
                                }
                                if (json != null) {
                                    withContext(Dispatchers.Main) { handleEvent(json) }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                    if (isActive) delay(2000)
                }
            }
        }
    }

    private fun handleEvent(ev: JSONObject) {
        val type = ev.optString("type")
        val data = ev.optJSONObject("data") ?: JSONObject()
        val sid = _state.value.sessionId

        when (type) {
            "server.connected" -> if (sid != null) scheduleRefresh(100)

            "session.text.delta" -> {
                val id = data.optString("assistantMessageID")
                if (sid == null || data.optString("sessionID") != sid || id.isEmpty()) return
                val sb = streamingText.getOrPut(id) { StringBuilder() }
                sb.append(data.optString("delta"))
                upsertStreaming(id, sb.toString(), streamingReasoning[id]?.toString())
            }

            "session.text.ended" -> {
                val id = data.optString("assistantMessageID")
                if (sid == null || data.optString("sessionID") != sid || id.isEmpty()) return
                val full = data.optString("text")
                if (full.isNotEmpty()) {
                    streamingText.getOrPut(id) { StringBuilder() }.apply {
                        clear()
                        append(full)
                    }
                }
                upsertStreaming(
                    id,
                    streamingText[id]?.toString().orEmpty(),
                    streamingReasoning[id]?.toString()
                )
            }

            "session.reasoning.delta" -> {
                val id = data.optString("assistantMessageID")
                if (sid == null || data.optString("sessionID") != sid || id.isEmpty()) return
                streamingReasoning.getOrPut(id) { StringBuilder() }.append(data.optString("delta"))
            }

            "session.execution.started" -> {
                if (sid == null || data.optString("sessionID") != sid) return
                _state.update { it.copy(busy = true, statusLine = "Working…") }
            }

            "session.tool.called" -> {
                if (sid == null || data.optString("sessionID") != sid) return
                val name = data.optString("name").ifEmpty { data.optString("tool") }
                _state.update {
                    it.copy(statusLine = if (name.isNotEmpty()) "Tool: $name" else "Running tool…")
                }
            }

            "session.tool.success", "session.tool.failed" -> {
                if (sid == null || data.optString("sessionID") != sid) return
                _state.update { it.copy(statusLine = "Working…") }
            }

            "session.text.started" -> {
                if (sid == null || data.optString("sessionID") != sid) return
                _state.update { it.copy(busy = true, statusLine = "Responding…") }
            }

            "session.execution.succeeded", "session.execution.failed", "session.idle" -> {
                if (sid == null || data.optString("sessionID") != sid) return
                val err = if (type == "session.execution.failed") {
                    data.optJSONObject("error")?.let { e ->
                        e.optString("message").ifEmpty { e.toString() }
                    }
                } else {
                    null
                }
                _state.update {
                    it.copy(busy = false, statusLine = "", error = err ?: it.error)
                }
                streamingText.clear()
                streamingReasoning.clear()
                scheduleRefresh(400)
            }

            "permission.asked" -> {
                val requestId = data.optString("id")
                val eventSid = data.optString("sessionID")
                val action = data.optString("action")
                if (eventSid.isNotEmpty() && requestId.isNotEmpty()) {
                    _state.update { it.copy(statusLine = "Auto-approving permission: $action") }
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching { client.replyPermission(eventSid, requestId, "once") }
                    }
                }
            }
        }
    }

    private fun upsertStreaming(id: String, text: String, reasoning: String?) {
        _state.update { st ->
            val idx = st.messages.indexOfFirst { it.id == id }
            val updated = if (idx >= 0) {
                val old = st.messages[idx]
                st.messages.toMutableList().also { list ->
                    list[idx] = old.copy(
                        text = if (text.isNotEmpty()) text else old.text,
                        reasoning = reasoning ?: old.reasoning
                    )
                }
            } else {
                st.messages + UiMessage(id, "assistant", text, reasoning.orEmpty())
            }
            st.copy(messages = updated, busy = true, statusLine = "Responding…")
        }
    }

    private fun scheduleRefresh(delayMs: Long) {
        viewModelScope.launch {
            delay(delayMs)
            refreshMessages()
        }
    }

    private fun refreshMessages() {
        val sid = _state.value.sessionId ?: return
        viewModelScope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { client.getMessages(sid) }
                // server returns newest-first; reverse to chronological
                val parsed = raw.reversed().mapNotNull { parseMessage(it) }
                if (!isActive) return@launch
                _state.update { st ->
                    if (st.sessionId != sid) st else st.copy(messages = parsed)
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(error = "Messages load failed: ${e.message}")
                }
            }
        }
    }

    private fun parseMessage(o: JSONObject): UiMessage? {
        val id = o.optString("id")
        if (id.isEmpty()) return null
        return when (o.optString("type")) {
            "user" -> UiMessage(id, "user", o.optString("text"))

            "assistant" -> {
                val text = StringBuilder()
                val reasoning = StringBuilder()
                val tools = ArrayList<String>()
                val content = o.optJSONArray("content")
                if (content != null) {
                    for (i in 0 until content.length()) {
                        val part = content.optJSONObject(i) ?: continue
                        when (part.optString("type")) {
                            "text" -> text.append(part.optString("text"))
                            "reasoning" -> reasoning.append(part.optString("text"))
                            "tool" -> {
                                val name = part.optString("name")
                                val status = part.optJSONObject("state")?.optString("status").orEmpty()
                                tools.add(name + if (status.isNotEmpty()) " ($status)" else "")
                            }
                        }
                    }
                }
                val error = o.optJSONObject("error")?.let { e ->
                    e.optString("message").ifEmpty { e.toString() }
                }
                UiMessage(
                    id = id,
                    role = "assistant",
                    text = text.toString(),
                    reasoning = reasoning.toString(),
                    tools = tools,
                    error = error
                )
            }

            else -> null
        }
    }
}
