package com.darren.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class Provider(val name: String, val url: String, val key: String, val model: String, val vision: String?)

object Online {
    val providers = listOf(
        Provider("Groq", "https://api.groq.com/openai/v1/chat/completions", BuildConfig.GROQ_KEY,
            "llama-3.1-8b-instant", "meta-llama/llama-4-scout-17b-16e-instruct"),
        Provider("Cerebras", "https://api.cerebras.ai/v1/chat/completions", BuildConfig.CEREBRAS_KEY, "llama3.1-8b", null),
        Provider("OpenRouter", "https://openrouter.ai/api/v1/chat/completions", BuildConfig.OPENROUTER_KEY,
            "meta-llama/llama-3.3-70b-instruct:free", null),
        Provider("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", BuildConfig.GEMINI_KEY,
            "gemini-2.0-flash", "gemini-2.0-flash"),
    )
    private val exhausted = mutableMapOf<String, LocalDate>()   // provider -> day its free limit was hit
    private val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()

    fun available(vision: Boolean = false) = providers.any { it.key.isNotBlank() && (!vision || it.vision != null) }
    fun isOnline(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Tries each free provider in turn; on 429/401/5xx moves to the next. Returns full text or null. */
    suspend fun chat(msgs: JSONArray, maxTok: Int, vision: Boolean, onText: (String) -> Unit): String? =
        withContext(Dispatchers.IO) {
            for (p in providers) {
                if (p.key.isBlank() || (vision && p.vision == null)) continue
                if (exhausted[p.name] == LocalDate.now()) continue
                val body = JSONObject().put("model", if (vision) p.vision else p.model).put("messages", msgs)
                    .put("max_tokens", maxTok).put("temperature", 0.7).put("top_p", 0.8).put("stream", true)
                val req = Request.Builder().url(p.url).header("Authorization", "Bearer ${p.key}")
                    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                try {
                    http.newCall(req).execute().use { r ->
                        if (r.code == 429) { exhausted[p.name] = LocalDate.now(); return@use }
                        if (!r.isSuccessful) return@use
                        val sb = StringBuilder()
                        val src = r.body!!.source()
                        while (true) {
                            val line = src.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val d = line.removePrefix("data:").trim()
                            if (d == "[DONE]") break
                            val delta = JSONObject(d).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")?.optString("content", "") ?: ""
                            if (delta.isNotEmpty()) { sb.append(delta); onText(sb.toString()) }
                        }
                        if (sb.isNotEmpty()) return@withContext sb.toString()
                    }
                } catch (_: Exception) { /* next provider */ }
            }
            null
        }
}
