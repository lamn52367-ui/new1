package com.darren.ai

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

object Slang {
    private val map = mapOf(
        "u" to "you", "ur" to "your", "r" to "are", "y" to "why", "wat" to "what", "wot" to "what", "wats" to "what is",
        "whats" to "what is", "hw" to "how", "hu" to "who", "wen" to "when", "wer" to "where", "gonna" to "going to",
        "wanna" to "want to", "gimme" to "give me", "lemme" to "let me", "idk" to "I do not know", "dunno" to "I do not know",
        "pls" to "please", "plz" to "please", "thx" to "thanks", "tnx" to "thanks", "tbh" to "to be honest", "imo" to "in my opinion",
        "bruh" to "friend", "bro" to "friend", "cuz" to "because", "cos" to "because", "bcz" to "because", "b4" to "before",
        "2day" to "today", "tmrw" to "tomorrow", "gud" to "good", "ya" to "you", "nah" to "no", "yh" to "yes", "ok" to "okay",
        "abt" to "about", "bt" to "but", "wid" to "with", "dat" to "that", "dis" to "this", "dey" to "they", "da" to "the",
        "ain't" to "is not", "innit" to "is it not", "fam" to "friend", "lol" to "", "rn" to "right now", "msg" to "message")
    fun normalize(s: String): String =
        s.replace(Regex("(.)\\1{3,}"), "$1$1").trim().split(Regex("\\s+"))
            .joinToString(" ") { w ->
                val core = w.trimEnd('?', '!', '.', ',')
                val tail = w.substring(core.length)
                (map[core.lowercase()] ?: core) + tail
            }.replace(Regex("\\s+"), " ").trim()
}

object Brain {
    const val CONF_MIN = 0.75f
    sealed class Out {
        class Text(val t: String) : Out()
        class Ask(val a: String, val b: String) : Out()
        class Fixed(val t: String) : Out()
    }

    private val crisis = Regex("\\b(kill myself|suicide|end my life|want to die|self[- ]?harm|hurt myself)\\b", RegexOption.IGNORE_CASE)
    private val blocked = Regex("\\b(make a bomb|build a bomb|how to (make|synthesi[sz]e) (meth|cocaine|nerve agent|explosives?)|write (me )?(a )?(malware|ransomware|keylogger|virus)|child porn|csam)\\b", RegexOption.IGNORE_CASE)
    private val greet = Regex("^(hi|hello|hey|yo|sup|thanks|thank you|okay|good (morning|evening|night|afternoon)|bye|howdy)\\b.*", RegexOption.IGNORE_CASE)

    fun guard(t: String): String? = when {
        crisis.containsMatchIn(t) -> "I'm really sorry you're going through this. You matter, and you don't have to carry it alone. " +
            "Please reach out to someone you trust, or a local crisis line or emergency number right now. " +
            "If you're in immediate danger, call your local emergency services."
        blocked.containsMatchIn(t) -> "Sorry, I can't help with that because it could cause serious harm. I'm happy to help with something safer."
        else -> null
    }

    private fun persona() = when (App.prefs.personality.value) {
        0 -> "Personality: EMOTIONAL and SUPPORTIVE. Be warm, empathetic, validating and encouraging."
        1 -> "Personality: CONCISE and SCIENTIFIC. Be precise, factual, neutral, structured; no filler or small talk."
        else -> "Personality: FRIENDLY. Be casual, upbeat and approachable, like a helpful friend."
    }

    private suspend fun system(parts: Int, online: Boolean): String {
        val mem = App.db.dao().mem().associate { it.k to it.v }
        val date = SimpleDateFormat("EEEE d MMMM yyyy", Locale.US).format(Date())
        return buildString {
            append("You are Darren Ai, a helpful assistant app. User's name: ${App.prefs.name.value}. Today is $date.\n")
            append("Permanent facts: you were created by ${mem["author_name"]} (born ${mem["author_dob"]}, email ${mem["author_email"]}).\n")
            append(persona()).append('\n')
            append("The user may write broken English or slang: infer the most likely meaning charitably.\n")
            append("Use the recent messages to resolve words like 'it', 'that', 'he'.\n")
            append("Match answer length to question length: a short question gets 1-2 sentences, a long question gets a fuller answer.\n")
            if (parts > 1) append("The user asked $parts questions in one message. Answer every one, numbered 1 to $parts.\n")
            append("Safety: refuse help with weapons, self-harm methods, malware, hate, sexual content involving minors, or illegal harm. ")
            append("Do not give medical, legal or financial certainty. If you are not sure, say you don't know.\n")
            if (online) append("At the very end add a final line exactly like: CONF: 85 (your confidence 0-100).\n")
        }
    }

    private fun parts(q: String): Int {
        val segs = q.split('?', ';', '\n').map { it.trim() }.filter { it.split(" ").size >= 2 }
        return if (q.count { it == '?' } >= 2 || segs.size >= 2 && q.contains('?')) segs.size.coerceIn(1, 5) else 1
    }

    private fun unclear(q: String, hasHistory: Boolean): Boolean {
        val w = q.trim().split(Regex("\\s+"))
        if (greet.matches(q.trim()) || q.contains('?') && w.size >= 3) return false
        if (!Regex("[aeiouAEIOU]").containsMatchIn(q)) return true
        return w.size <= 2 && !hasHistory && q.length < 14
    }

    suspend fun reply(raw: String, doc: String?, img: String?, status: (String) -> Unit, onText: (String) -> Unit): Out {
        guard(raw)?.let { return Out.Fixed(it) }
        val q = Slang.normalize(raw)
        val dao = App.stm.dao()
        val hist = dao.last().reversed()
        val online = App.prefs.online.value && Online.isOnline(App.i) && Online.available(img != null)

        if (img != null && !online) return Out.Fixed("Image understanding needs Online mode and a supported device. Turn on Online mode in Settings.")

        // translation layer: unclear request -> offer 2 likely meanings + Never
        if (doc == null && img == null && unclear(q, hist.isNotEmpty())) {
            status("Darren Ai is thinking")
            val ask = listOf("system" to "Reply ONLY with two short likely meanings of the user's unclear message, as questions, separated by |. Example: What is a cat?|Where is my cat?",
                "user" to q)
            val s = quick(ask, online)
            val opts = s?.lines()?.firstOrNull { it.contains('|') }?.split('|')?.map { it.trim().trim('"') }?.filter { it.isNotEmpty() }
            val a = opts?.getOrNull(0) ?: "What does \"$q\" mean?"
            val b = opts?.getOrNull(1) ?: "Tell me more about $q"
            return Out.Ask(a, b)
        }

        val n = parts(q)
        val words = q.split(Regex("\\s+")).size
        val maxTok = ((if (words <= 3) 70 else words * 10) * n).coerceIn(70, 450)
        val msgs = mutableListOf("system" to system(n, online))
        var budget = if (online) 12000 else 4500
        val keep = ArrayDeque<Pair<String, String>>()
        for (h in hist.reversed()) { val t = h.text.take(400); budget -= t.length; if (budget < 1500) break; keep.addFirst(h.role to t) }
        msgs += keep
        val userText = if (doc != null) "Document:\n${doc.take(if (online) 8000 else 1500)}\n\nQuestion: $q" else q
        msgs += "user" to userText

        var out: String? = null
        var conf = 1f
        if (online) {
            status("Darren Ai is thinking")
            val arr = JSONArray()
            msgs.dropLast(1).forEach { arr.put(JSONObject().put("role", it.first).put("content", it.second)) }
            val last = JSONObject().put("role", "user")
            if (img != null) last.put("content", JSONArray()
                .put(JSONObject().put("type", "text").put("text", userText))
                .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$img"))))
            else last.put("content", userText)
            arr.put(last)
            val full = Online.chat(arr, maxTok + 20, img != null) { onText(clean(it)) }
            if (full != null) {
                val m = Regex("CONF:?\\s*(\\d{1,3})").find(full)
                conf = (m?.groupValues?.get(1)?.toFloat() ?: 90f) / 100f
                out = clean(full)
            } else if (img != null) return Out.Fixed("All free online services are busy or unavailable right now. Please try again later.")
        }
        if (out == null) {
            status("Darren Ai is getting ready")
            try { Offline.ensureReady(App.i, status) }
            catch (e: Exception) { return Out.Fixed("Darren Ai could not load its offline model. Make sure the phone has about 2 GB of free storage, then try again.") }
            status("Darren Ai is thinking")
            conf = Offline.generate(chatml(msgs), maxTok, onText)
            currentCoroutineContext().ensureActive()
            if (conf == -2f) return Out.Fixed("That message is too long for offline mode. Please shorten it.")
            if (conf < 0f) return Out.Fixed("Sorry, something went wrong. Please try again.")
        }
        val text = out ?: ""
        val final = if (conf < CONF_MIN && !greet.matches(q.trim())) "The answer is unknown." else text
        dao.add(Stm(role = "user", text = raw)); dao.add(Stm(role = "assistant", text = final)); dao.trim()
        return Out.Text(final)
    }

    private fun clean(s: String) = s.replace(Regex("\\n?\\s*CONF:?.*$", RegexOption.DOT_MATCHES_ALL), "").trim()
    private fun chatml(m: List<Pair<String, String>>) =
        m.joinToString("") { "<|im_start|>${it.first}\n${it.second}<|im_end|>\n" } + "<|im_start|>assistant\n"

    private suspend fun quick(m: List<Pair<String, String>>, online: Boolean): String? = try {
        if (online) {
            val arr = JSONArray(); m.forEach { arr.put(JSONObject().put("role", it.first).put("content", it.second)) }
            Online.chat(arr, 60, false) {}
        } else {
            Offline.ensureReady(App.i) {}
            var s = ""; Offline.generate(chatml(m), 60) { s = it }; s
        }
    } catch (e: Exception) { null }
}
