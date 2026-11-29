package com.mindtype.ai.keyboard.ai

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class AIEngineService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var activeJob: Job? = null
    private lateinit var apiKeyManager: GroqApiKeyManager

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    override fun onCreate() {
        super.onCreate()
        apiKeyManager = GroqApiKeyManager(applicationContext)
    }

    private val binder = object : IAIEngineService.Stub() {
        override fun generateText(
            prompt: String,
            context: String,
            preferRemote: Boolean,
            callback: IAICallback
        ) {
            activeJob?.cancel()
            activeJob = serviceScope.launch {
                try {
                    val apiKey = apiKeyManager.getApiKey()
                    if (apiKey.isNullOrBlank()) {
                        callback.onError("Groq API key not set. Open MindType AI app to enter your key.")
                        return@launch
                    }

                    val model = apiKeyManager.getModel()
                    streamGroqCompletion(
                        apiKey = apiKey,
                        model = model,
                        prompt = prompt,
                        context = context,
                        callback = callback
                    )
                    if (isActive) {
                        callback.onComplete()
                    }
                } catch (_: CancellationException) {
                    // Task cancelled intentionally by user or newer request
                } catch (e: Exception) {
                    runCatching {
                        callback.onError(e.localizedMessage ?: "Groq generation failed")
                    }
                }
            }
        }

        override fun cancelGeneration() {
            activeJob?.cancel()
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun streamGroqCompletion(
        apiKey: String,
        model: String,
        prompt: String,
        context: String,
        callback: IAICallback
    ) {
        val systemInstruction = buildString {
            append("You are an AI keyboard writing assistant. ")
            append("Return ONLY the requested output text without conversational filler, markdown wrappers, or quotes unless explicitly asked.")
            if (context.isNotBlank()) {
                append("\nAdditional context: ").append(context)
            }
        }

        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemInstruction))
            put(JSONObject().put("role", "user").put("content", prompt))
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.4)
            put("max_tokens", 512)
            put("stream", true)
            if (model.startsWith("openai/gpt-oss")) {
                put("reasoning_effort", "low")
            }
        }

        val request = Request.Builder()
            .url(GROQ_CHAT_COMPLETIONS_URL)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = httpClient.newCall(request)
        val tokenBuffer = StringBuilder(128)
        var lastFlushMs = SystemClock.elapsedRealtime()

        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errorBody = response.body?.string().orEmpty()
                    throw IOException(extractGroqErrorMessage(response.code, errorBody))
                }

                val source = response.body?.source()
                    ?: throw IOException("Empty response stream from Groq API")

                while (!source.exhausted() && serviceScope.isActive) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue

                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    if (data.isEmpty()) continue

                    val chunkJson = JSONObject(data)
                    val choices = chunkJson.optJSONArray("choices") ?: continue
                    if (choices.length() == 0) continue

                    val delta = choices.getJSONObject(0).optJSONObject("delta") ?: continue
                    val token = delta.optString("content", "")
                    if (token.isNotEmpty()) {
                        tokenBuffer.append(token)
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastFlushMs >= IPC_BATCH_INTERVAL_MS || tokenBuffer.length >= IPC_BATCH_CHAR_THRESHOLD) {
                            callback.onTokenReceived(tokenBuffer.toString())
                            tokenBuffer.setLength(0)
                            lastFlushMs = now
                        }
                    }
                }

                if (tokenBuffer.isNotEmpty() && serviceScope.isActive) {
                    callback.onTokenReceived(tokenBuffer.toString())
                    tokenBuffer.setLength(0)
                }
            }
        } finally {
            if (!call.isCanceled()) {
                call.cancel()
            }
        }
    }

    private fun extractGroqErrorMessage(code: Int, body: String): String {
        return try {
            val json = JSONObject(body)
            val msg = json.optJSONObject("error")?.optString("message")
            if (!msg.isNullOrBlank()) {
                "Groq Error ($code): $msg"
            } else {
                "Groq API request failed with HTTP $code"
            }
        } catch (_: Exception) {
            when (code) {
                401 -> "Invalid Groq API Key (401). Please check your key in MindType settings."
                429 -> "Groq rate limit exceeded (429). Try again shortly."
                else -> "Groq API error (HTTP $code)"
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        activeJob?.cancel()
        serviceScope.cancel()
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
    }

    companion object {
        private const val GROQ_CHAT_COMPLETIONS_URL =
            "https://api.groq.com/openai/v1/chat/completions"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val IPC_BATCH_INTERVAL_MS = 65L
        private const val IPC_BATCH_CHAR_THRESHOLD = 48
    }
}