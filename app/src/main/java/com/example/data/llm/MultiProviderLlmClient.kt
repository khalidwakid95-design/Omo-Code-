package com.example.data.llm

import com.example.data.local.ProviderConfigEntity
import com.example.data.local.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

class MultiProviderLlmClient(private val baseClient: OkHttpClient) {

    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    class ProviderHttpException(val statusCode: Int, message: String) : Exception(message)

    suspend fun completeWithFailover(
        candidates: List<ProviderConfigEntity>,
        systemPrompt: String,
        messages: List<LlmChatMessage>,
        tools: List<LlmToolDefinition>,
        allowFailover: Boolean,
        onAttemptFailed: suspend (ProviderConfigEntity, Int, String) -> Unit
    ): Result<LlmCompletionResult> = withContext(Dispatchers.IO) {
        if (candidates.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("No enabled API provider or AirLLM endpoint configured. Add a key in the Providers tab.")
            )
        }

        val notes = mutableListOf<String>()
        val maxAttempts = if (allowFailover) candidates.size else 1

        for (i in 0 until maxAttempts) {
            val provider = candidates[i]
            val start = System.currentTimeMillis()
            try {
                val result = callSingleProvider(provider, systemPrompt, messages, tools, start)
                return@withContext Result.success(
                    result.copy(
                        wasFailover = i > 0,
                        failoverNotes = notes.toList()
                    )
                )
            } catch (e: Exception) {
                val code = (e as? ProviderHttpException)?.statusCode ?: 0
                val reason = e.message ?: "Request failed"
                onAttemptFailed(provider, code, reason)
                notes += "${provider.label} (${provider.modelId}): $reason"
                val shouldRetryNext = allowFailover && i + 1 < maxAttempts
                if (!shouldRetryNext) {
                    return@withContext Result.failure(
                        IllegalStateException(notes.joinToString("\n"))
                    )
                }
            }
        }
        Result.failure(IllegalStateException("All configured providers failed.\n${notes.joinToString("\n")}"))
    }

    suspend fun testConnection(provider: ProviderConfigEntity): Result<Pair<Long, String>> =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            runCatching {
                val res = callSingleProvider(
                    provider = provider,
                    systemPrompt = "Reply with only OK.",
                    messages = listOf(LlmChatMessage(role = "user", text = "Ping")),
                    tools = emptyList(),
                    startMs = start,
                    maxTokens = 16
                )
                res.latencyMs to (res.text.trim().ifBlank { "Connected" })
            }
        }

    private fun callSingleProvider(
        provider: ProviderConfigEntity,
        systemPrompt: String,
        messages: List<LlmChatMessage>,
        tools: List<LlmToolDefinition>,
        startMs: Long,
        maxTokens: Int = 4096
    ): LlmCompletionResult {
        val type = runCatching { ProviderType.valueOf(provider.providerType) }
            .getOrDefault(ProviderType.CUSTOM_OPENAI)

        if (type.requiresApiKey && provider.apiKey.isBlank()) {
            throw ProviderHttpException(401, "Missing API key for ${provider.label}")
        }

        return when (type) {
            ProviderType.ANTHROPIC -> callAnthropic(provider, systemPrompt, messages, tools, startMs, maxTokens)
            ProviderType.GEMINI -> callGemini(provider, systemPrompt, messages, tools, startMs, maxTokens)
            ProviderType.OPENAI,
            ProviderType.OPENROUTER,
            ProviderType.GROQ,
            ProviderType.DEEPSEEK,
            ProviderType.AIRLLM_LOCAL,
            ProviderType.KILO_FREE,
            ProviderType.CUSTOM_OPENAI -> callOpenAiCompatible(provider, systemPrompt, messages, tools, startMs, maxTokens)
        }
    }

    private fun callAnthropic(
        provider: ProviderConfigEntity,
        systemPrompt: String,
        messages: List<LlmChatMessage>,
        tools: List<LlmToolDefinition>,
        startMs: Long,
        maxTokens: Int
    ): LlmCompletionResult {
        val url = provider.baseUrl.ifBlank { ProviderType.ANTHROPIC.defaultBaseUrl }
        val anthropicMessages = JSONArray()

        for (msg in messages) {
            when (msg.role) {
                "user" -> {
                    anthropicMessages.put(JSONObject().apply {
                        put("role", "user")
                        put("content", msg.text)
                    })
                }
                "assistant" -> {
                    val contentArr = JSONArray()
                    if (msg.text.isNotBlank()) {
                        contentArr.put(JSONObject().apply {
                            put("type", "text")
                            put("text", msg.text)
                        })
                    }
                    for (tc in msg.toolCalls) {
                        contentArr.put(JSONObject().apply {
                            put("type", "tool_use")
                            put("id", tc.id)
                            put("name", tc.name)
                            put("input", runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject()))
                        })
                    }
                    anthropicMessages.put(JSONObject().apply {
                        put("role", "assistant")
                        put("content", contentArr)
                    })
                }
                "tool" -> {
                    anthropicMessages.put(JSONObject().apply {
                        put("role", "user")
                        put("content", JSONArray().apply {
                            put(JSONObject().apply {
                                put("type", "tool_result")
                                put("tool_use_id", msg.toolCallId)
                                put("content", msg.text)
                            })
                        })
                    })
                }
            }
        }

        val bodyJson = JSONObject().apply {
            put("model", provider.modelId)
            put("max_tokens", maxTokens)
            if (systemPrompt.isNotBlank()) put("system", systemPrompt)
            put("messages", anthropicMessages)
            if (tools.isNotEmpty()) {
                put("tools", JSONArray().apply {
                    for (t in tools) {
                        put(JSONObject().apply {
                            put("name", t.name)
                            put("description", t.description)
                            put("input_schema", t.parametersSchema)
                        })
                    }
                })
            }
        }

        val request = Request.Builder()
            .url(url)
            .header("x-api-key", provider.apiKey.trim())
            .header("anthropic-version", "2023-06-01")
            .header("content-type", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw ProviderHttpException(resp.code, extractErrorMessage(resp.code, raw))
            }
            val json = JSONObject(raw)
            val contentArr = json.optJSONArray("content") ?: JSONArray()
            val textParts = mutableListOf<String>()
            val toolCalls = mutableListOf<LlmToolCall>()
            for (i in 0 until contentArr.length()) {
                val block = contentArr.getJSONObject(i)
                when (block.optString("type")) {
                    "text" -> textParts += block.optString("text", "")
                    "tool_use" -> {
                        toolCalls += LlmToolCall(
                            id = block.optString("id").ifBlank { UUID.randomUUID().toString() },
                            name = block.optString("name"),
                            argumentsJson = block.optJSONObject("input")?.toString() ?: "{}"
                        )
                    }
                }
            }
            val usage = json.optJSONObject("usage")
            val inTok = usage?.optInt("input_tokens", 0) ?: 0
            val outTok = usage?.optInt("output_tokens", 0) ?: 0
            val cacheTok = usage?.optInt("cache_read_input_tokens", 0) ?: 0

            return LlmCompletionResult(
                text = textParts.joinToString("\n").trim(),
                toolCalls = toolCalls,
                inputTokens = inTok,
                outputTokens = outTok,
                cachedTokens = cacheTok,
                latencyMs = System.currentTimeMillis() - startMs,
                usedProvider = provider,
                wasFailover = false
            )
        }
    }

    private fun callGemini(
        provider: ProviderConfigEntity,
        systemPrompt: String,
        messages: List<LlmChatMessage>,
        tools: List<LlmToolDefinition>,
        startMs: Long,
        maxTokens: Int
    ): LlmCompletionResult {
        val base = provider.baseUrl.ifBlank { ProviderType.GEMINI.defaultBaseUrl }.trimEnd('/')
        val url = "$base/models/${provider.modelId}:generateContent?key=${provider.apiKey.trim()}"

        val contents = JSONArray()
        for (msg in messages) {
            when (msg.role) {
                "user" -> {
                    contents.put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", msg.text)))
                    })
                }
                "assistant" -> {
                    val parts = JSONArray()
                    if (msg.text.isNotBlank()) parts.put(JSONObject().put("text", msg.text))
                    for (tc in msg.toolCalls) {
                        parts.put(JSONObject().apply {
                            put("functionCall", JSONObject().apply {
                                put("name", tc.name)
                                put("args", runCatching { JSONObject(tc.argumentsJson) }.getOrDefault(JSONObject()))
                            })
                        })
                    }
                    contents.put(JSONObject().apply {
                        put("role", "model")
                        put("parts", parts)
                    })
                }
                "tool" -> {
                    contents.put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().apply {
                            put("functionResponse", JSONObject().apply {
                                put("name", msg.toolName)
                                put("response", JSONObject().put("result", msg.text))
                            })
                        }))
                    })
                }
            }
        }

        val bodyJson = JSONObject().apply {
            if (systemPrompt.isNotBlank()) {
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                })
            }
            put("contents", contents)
            put("generationConfig", JSONObject().apply {
                put("maxOutputTokens", maxTokens)
            })
            if (tools.isNotEmpty()) {
                put("tools", JSONArray().put(JSONObject().apply {
                    put("functionDeclarations", JSONArray().apply {
                        for (t in tools) {
                            put(JSONObject().apply {
                                put("name", t.name)
                                put("description", t.description)
                                put("parameters", sanitizeSchemaForGemini(t.parametersSchema))
                            })
                        }
                    })
                }))
            }
        }

        val request = Request.Builder()
            .url(url)
            .header("content-type", "application/json")
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw ProviderHttpException(resp.code, extractErrorMessage(resp.code, raw))
            }
            val json = JSONObject(raw)
            val candidates = json.optJSONArray("candidates") ?: JSONArray()
            val parts = if (candidates.length() > 0) {
                candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
            } else JSONArray()

            val textParts = mutableListOf<String>()
            val toolCalls = mutableListOf<LlmToolCall>()
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                if (part.has("text")) {
                    textParts += part.optString("text", "")
                }
                if (part.has("functionCall")) {
                    val fc = part.getJSONObject("functionCall")
                    toolCalls += LlmToolCall(
                        id = UUID.randomUUID().toString(),
                        name = fc.optString("name"),
                        argumentsJson = fc.optJSONObject("args")?.toString() ?: "{}"
                    )
                }
            }

            val usage = json.optJSONObject("usageMetadata")
            val inTok = usage?.optInt("promptTokenCount", 0) ?: 0
            val outTok = usage?.optInt("candidatesTokenCount", 0) ?: 0
            val cacheTok = usage?.optInt("cachedContentTokenCount", 0) ?: 0

            return LlmCompletionResult(
                text = textParts.joinToString("\n").trim(),
                toolCalls = toolCalls,
                inputTokens = inTok,
                outputTokens = outTok,
                cachedTokens = cacheTok,
                latencyMs = System.currentTimeMillis() - startMs,
                usedProvider = provider,
                wasFailover = false
            )
        }
    }

    private fun callOpenAiCompatible(
        provider: ProviderConfigEntity,
        systemPrompt: String,
        messages: List<LlmChatMessage>,
        tools: List<LlmToolDefinition>,
        startMs: Long,
        maxTokens: Int
    ): LlmCompletionResult {
        val url = provider.baseUrl.trim()
        val oaiMessages = JSONArray()
        if (systemPrompt.isNotBlank()) {
            oaiMessages.put(JSONObject().apply {
                put("role", "system")
                put("content", systemPrompt)
            })
        }

        for (msg in messages) {
            when (msg.role) {
                "user" -> oaiMessages.put(JSONObject().apply {
                    put("role", "user")
                    put("content", msg.text)
                })
                "assistant" -> {
                    val obj = JSONObject().apply {
                        put("role", "assistant")
                        put("content", if (msg.text.isNotBlank()) msg.text else JSONObject.NULL)
                    }
                    if (msg.toolCalls.isNotEmpty()) {
                        obj.put("tool_calls", JSONArray().apply {
                            for (tc in msg.toolCalls) {
                                put(JSONObject().apply {
                                    put("id", tc.id)
                                    put("type", "function")
                                    put("function", JSONObject().apply {
                                        put("name", tc.name)
                                        put("arguments", tc.argumentsJson)
                                    })
                                })
                            }
                        })
                    }
                    oaiMessages.put(obj)
                }
                "tool" -> oaiMessages.put(JSONObject().apply {
                    put("role", "tool")
                    put("tool_call_id", msg.toolCallId)
                    put("content", msg.text)
                })
            }
        }

        val bodyJson = JSONObject().apply {
            put("model", provider.modelId)
            put("messages", oaiMessages)
            put("max_tokens", maxTokens)
            if (tools.isNotEmpty()) {
                put("tool_choice", "auto")
                put("tools", JSONArray().apply {
                    for (t in tools) {
                        put(JSONObject().apply {
                            put("type", "function")
                            put("function", JSONObject().apply {
                                put("name", t.name)
                                put("description", t.description)
                                put("parameters", t.parametersSchema)
                            })
                        })
                    }
                })
            }
        }

        val builder = Request.Builder()
            .url(url)
            .header("content-type", "application/json")
        if (url.contains("openrouter.ai", ignoreCase = true)) {
            builder.header("HTTP-Referer", "https://omocode.app")
            builder.header("X-Title", "Omo Code")
        }
        if (provider.apiKey.isNotBlank()) {
            builder.header("Authorization", "Bearer ${provider.apiKey.trim()}")
        }
        val request = builder
            .post(bodyJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw ProviderHttpException(resp.code, extractErrorMessage(resp.code, raw))
            }
            val json = JSONObject(raw)
            val choices = json.optJSONArray("choices") ?: JSONArray()
            val messageObj = if (choices.length() > 0) choices.getJSONObject(0).optJSONObject("message") else null

            var contentText = messageObj?.optString("content", "")?.takeIf { it != "null" }.orEmpty()
            val toolCalls = mutableListOf<LlmToolCall>()
            val rawCalls = messageObj?.optJSONArray("tool_calls")
            if (rawCalls != null) {
                for (i in 0 until rawCalls.length()) {
                    val tcObj = rawCalls.getJSONObject(i)
                    val fn = tcObj.optJSONObject("function") ?: continue
                    toolCalls += LlmToolCall(
                        id = tcObj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        name = fn.optString("name"),
                        argumentsJson = fn.optString("arguments").takeIf { it.isNotBlank() && it != "null" } ?: "{}"
                    )
                }
            }

            // Fallback parser for local AirLLM / open-source models emitting <tool_call>...</tool_call>
            if (toolCalls.isEmpty() && contentText.contains("<tool_call>")) {
                val regex = Regex("<tool_call>\\s*(\\{.*?\\})\\s*</tool_call>", RegexOption.DOT_MATCHES_ALL)
                for (m in regex.findAll(contentText)) {
                    runCatching {
                        val obj = JSONObject(m.groupValues[1])
                        val name = obj.optString("name")
                        val args = obj.opt("arguments")?.toString() ?: "{}"
                        if (name.isNotBlank()) {
                            toolCalls += LlmToolCall(UUID.randomUUID().toString(), name, args)
                        }
                    }
                }
                contentText = contentText.replace(regex, "").trim()
            }

            val usage = json.optJSONObject("usage")
            val inTok = usage?.optInt("prompt_tokens", 0)
                ?: ((systemPrompt.length + messages.sumOf { it.text.length }) / 4).coerceAtLeast(1)
            val outTok = usage?.optInt("completion_tokens", 0)
                ?: (contentText.length / 4).coerceAtLeast(1)
            val cacheTok = usage?.optJSONObject("prompt_tokens_details")?.optInt("cached_tokens", 0) ?: 0

            return LlmCompletionResult(
                text = contentText,
                toolCalls = toolCalls,
                inputTokens = inTok,
                outputTokens = outTok,
                cachedTokens = cacheTok,
                latencyMs = System.currentTimeMillis() - startMs,
                usedProvider = provider,
                wasFailover = false
            )
        }
    }

    private fun sanitizeSchemaForGemini(schema: JSONObject): JSONObject {
        val copy = JSONObject(schema.toString())
        copy.remove("additionalProperties")
        return copy
    }

    private fun extractErrorMessage(code: Int, rawBody: String): String {
        val parsed = runCatching {
            val json = JSONObject(rawBody)
            json.optJSONObject("error")?.optString("message")
                ?: json.optString("message")
                ?: rawBody
        }.getOrDefault(rawBody)
        return "HTTP $code: ${parsed.take(220).ifBlank { "Request failed" }}"
    }

    suspend fun fetchAvailableModels(
        providerType: ProviderType,
        baseUrl: String,
        apiKey: String
    ): Result<List<FetchedModelInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanKey = apiKey.trim()
            if (providerType.requiresApiKey && providerType != ProviderType.OPENROUTER && cleanKey.isBlank()) {
                error("Enter an API key first to fetch live models for ${providerType.displayName}.")
            }

            val modelsUrl = buildModelsEndpointUrl(providerType, baseUrl, cleanKey)
            val reqBuilder = Request.Builder().url(modelsUrl).get()
            when (providerType) {
                ProviderType.ANTHROPIC -> {
                    reqBuilder.header("x-api-key", cleanKey)
                    reqBuilder.header("anthropic-version", "2023-06-01")
                }
                ProviderType.GEMINI -> Unit // API key already in query param
                else -> {
                    if (cleanKey.isNotBlank()) {
                        reqBuilder.header("Authorization", "Bearer $cleanKey")
                    }
                    if (providerType == ProviderType.OPENROUTER) {
                        reqBuilder.header("HTTP-Referer", "https://omocode.app")
                        reqBuilder.header("X-Title", "Omo Code")
                    }
                }
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw ProviderHttpException(resp.code, extractErrorMessage(resp.code, raw))
                }
                val parsed = parseModelsResponse(providerType, raw)
                if (parsed.isEmpty()) {
                    error("No chat models returned by ${providerType.displayName} API.")
                }
                parsed
            }
        }
    }

    companion object {
        fun buildModelsEndpointUrl(
            providerType: ProviderType,
            baseUrl: String,
            apiKey: String
        ): String {
            val cleanBase = baseUrl.trim().ifBlank { providerType.defaultBaseUrl }.trimEnd('/')
            return when (providerType) {
                ProviderType.GEMINI -> "$cleanBase/models?key=${apiKey.trim()}"
                ProviderType.ANTHROPIC -> {
                    if (cleanBase.endsWith("/messages")) cleanBase.removeSuffix("/messages") + "/models"
                    else "$cleanBase/models"
                }
                else -> {
                    when {
                        cleanBase.endsWith("/chat/completions") -> cleanBase.removeSuffix("/chat/completions") + "/models"
                        cleanBase.endsWith("/models") -> cleanBase
                        else -> "$cleanBase/models"
                    }
                }
            }
        }

        fun parseModelsResponse(providerType: ProviderType, rawJson: String): List<FetchedModelInfo> {
            val root = JSONObject(rawJson)
            return when (providerType) {
                ProviderType.GEMINI -> {
                    val arr = root.optJSONArray("models") ?: JSONArray()
                    val out = mutableListOf<FetchedModelInfo>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val methods = obj.optJSONArray("supportedGenerationMethods")
                        val supportsGen = if (methods == null) true else (0 until methods.length()).any {
                            methods.optString(it) == "generateContent"
                        }
                        if (!supportsGen) continue
                        val rawName = obj.optString("name").removePrefix("models/")
                        if (rawName.isBlank() || rawName.contains("embedding", true) || rawName.contains("aqa", true)) continue
                        val display = obj.optString("displayName").ifBlank { rawName }
                        val ctx = obj.optInt("inputTokenLimit", 0)
                        val isFree = rawName.contains("flash", ignoreCase = true) || rawName.contains("gemma", ignoreCase = true)
                        out += FetchedModelInfo(
                            id = rawName,
                            displayName = display,
                            isFree = isFree,
                            contextLength = ctx
                        )
                    }
                    out.sortedWith(compareByDescending<FetchedModelInfo> { it.isFree }.thenBy { it.id })
                }

                ProviderType.ANTHROPIC -> {
                    val arr = root.optJSONArray("data") ?: JSONArray()
                    val out = mutableListOf<FetchedModelInfo>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id")
                        if (id.isBlank()) continue
                        val display = obj.optString("display_name").ifBlank { id }
                        out += FetchedModelInfo(id = id, displayName = display, isFree = false)
                    }
                    out.sortedByDescending { it.id }
                }

                else -> {
                    val arr = root.optJSONArray("data") ?: root.optJSONArray("models") ?: JSONArray()
                    val out = mutableListOf<FetchedModelInfo>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").ifBlank { obj.optString("model") }
                        if (id.isBlank()) continue
                        if (isNonChatUtilityModel(id, providerType)) continue
                        val display = obj.optString("name").ifBlank { id }
                        val ctx = obj.optInt("context_length", obj.optInt("context_window", 0))
                        val pricing = obj.optJSONObject("pricing")
                        val promptPerToken = pricing?.optString("prompt")?.toDoubleOrNull()
                        val completionPerToken = pricing?.optString("completion")?.toDoubleOrNull()
                        val promptPer1M = promptPerToken?.let { it * 1_000_000.0 }
                        val completionPer1M = completionPerToken?.let { it * 1_000_000.0 }

                        val isFree = when (providerType) {
                            ProviderType.OPENROUTER -> id.endsWith(":free") ||
                                (promptPerToken != null && completionPerToken != null && promptPerToken == 0.0 && completionPerToken == 0.0)
                            ProviderType.GROQ -> true // Groq provides free-tier access across chat models
                            ProviderType.KILO_FREE -> id.startsWith("kilo-auto/") || id.endsWith(":free")
                            ProviderType.AIRLLM_LOCAL, ProviderType.CUSTOM_OPENAI -> true
                            else -> false
                        }
                        out += FetchedModelInfo(
                            id = id,
                            displayName = display,
                            isFree = isFree,
                            contextLength = ctx,
                            promptPricePer1M = promptPer1M,
                            completionPricePer1M = completionPer1M
                        )
                    }
                    out.sortedWith(
                        compareByDescending<FetchedModelInfo> { it.isFree }
                            .thenByDescending { it.contextLength }
                            .thenBy { it.id }
                    )
                }
            }
        }

        private fun isNonChatUtilityModel(id: String, type: ProviderType): Boolean {
            val low = id.lowercase()
            if (low.contains("whisper") || low.contains("tts") || low.contains("embedding") ||
                low.contains("moderation") || low.contains("guard") || low.contains("dall-e") ||
                low.contains("imagen") || low.contains("veo") || low.contains("realtime") ||
                low.contains("transcribe") || low.contains("sora")
            ) {
                return true
            }
            if (type == ProviderType.OPENAI) {
                return !(low.startsWith("gpt-") || low.startsWith("o1") || low.startsWith("o3") ||
                    low.startsWith("o4") || low.startsWith("chatgpt"))
            }
            return false
        }

        fun rankBestFreeModel(
            providerType: ProviderType,
            models: List<FetchedModelInfo>
        ): FetchedModelInfo? {
            if (models.isEmpty()) return null
            val pool = models.filter { it.isFree }.ifEmpty { models }
            return pool.maxByOrNull { scoreCodingModel(providerType, it) }
        }

        internal fun scoreCodingModel(providerType: ProviderType, m: FetchedModelInfo): Int {
            val low = m.id.lowercase()
            var score = 0
            if (m.isFree) score += 500
            if (low.endsWith(":free")) score += 60
            if (low.contains("coder") || low.contains("codestral") || low.contains("devstral")) score += 140
            if (low.contains("deepseek-r1") || low.contains("deepseek-v3") || low.contains("deepseek-chat")) score += 110
            if (low.contains("qwen3") || low.contains("qwen-2.5") || low.contains("qwen2.5")) score += 95
            if (low.contains("gemini-2.5-flash") && !low.contains("lite")) score += 115
            else if (low.contains("gemini-2.5-flash")) score += 75
            else if (low.contains("gemini-2.0-flash")) score += 90
            if (low.contains("flash-lite") || low.contains("8b") || low.contains("mini")) score -= 15
            if (low.contains("llama-3.3-70b") || low.contains("llama-4")) score += 95
            if (low.contains("claude-3-5-haiku") || low.contains("haiku")) score += 80
            if (low.contains("gpt-4o-mini")) score += 85
            if (low.contains("70b") || low.contains("72b") || low.contains("32b") || low.contains("27b")) score += 25
            if (low.contains("480b")) score += 35
            score += (m.contextLength / 8192).coerceIn(0, 30)
            if (low.contains("exp") || low.contains("preview") || low.contains("thinking")) score -= 8
            if (providerType == ProviderType.OPENROUTER && low == "openrouter/free") score -= 10
            return score
        }

        fun defaultBestFreeModelId(providerType: ProviderType): String = when (providerType) {
            ProviderType.OPENROUTER -> "qwen/qwen3-coder:free"
            ProviderType.GEMINI -> "gemini-2.5-flash"
            ProviderType.GROQ -> "llama-3.3-70b-versatile"
            ProviderType.DEEPSEEK -> "deepseek-chat"
            ProviderType.OPENAI -> "gpt-4o-mini"
            ProviderType.ANTHROPIC -> "claude-3-5-haiku-20241022"
            ProviderType.AIRLLM_LOCAL -> "Qwen/Qwen2.5-Coder-7B-Instruct"
            ProviderType.KILO_FREE -> "kilo-auto/free"
            ProviderType.CUSTOM_OPENAI -> "qwen2.5-coder:7b"
        }
    }
}
