package com.darren.ai

import android.app.Application
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class Vm(app: Application) : AndroidViewModel(app) {
    val dao = App.db.dao()
    val prefs = App.prefs
    val chatId = MutableStateFlow<Long?>(null)
    val messages = chatId.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.msgs(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val chats = dao.chats().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val todos = dao.todos().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val notes = dao.notes().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    var status by mutableStateOf("")
    var streaming by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    var docName by mutableStateOf<String?>(null)
    var image by mutableStateOf<String?>(null)
    private var docText: String? = null
    private var job: Job? = null
    private var tts: TextToSpeech? = null

    init { viewModelScope.launch(Dispatchers.IO) { App.stm.dao().clear() } }  // every launch = new chat

    fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty() || busy) return
        val doc = docText; val dn = docName; val img = image
        docText = null; docName = null; image = null
        busy = true
        job = viewModelScope.launch(Dispatchers.Default) {
            try {
                val id = chatId.value ?: dao.addChat(Chat(title = t.take(32))).also { chatId.value = it }
                dao.addMsg(Msg(chatId = id, role = "user", text = t + (dn?.let { "\n\uD83D\uDCCE $it" } ?: "") + if (img != null) "\n\uD83D\uDDBC image" else ""))
                status = "Darren Ai is thinking"
                when (val o = Brain.reply(t, doc, img, { status = it }, { streaming = it })) {
                    is Brain.Out.Text -> { dao.addMsg(Msg(chatId = id, role = "assistant", text = o.t)); speak(o.t) }
                    is Brain.Out.Fixed -> dao.addMsg(Msg(chatId = id, role = "assistant", text = o.t))
                    is Brain.Out.Ask -> dao.addMsg(Msg(chatId = id, role = "assistant", text = "I'm not sure what you mean. Did you mean:", options = o.a + "|" + o.b))
                }
            } finally { busy = false; streaming = null; status = "" }
        }
    }
    fun stop() { job?.cancel(); Llama.nativeStop() }

    fun choose(m: Msg, answer: String?) = viewModelScope.launch(Dispatchers.IO) {
        dao.updMsg(m.copy(options = ""))
        if (answer != null) withContext(Dispatchers.Main) { send(answer) }   // "Never" -> just stop
    }

    fun newChat() { stop(); chatId.value = null; viewModelScope.launch(Dispatchers.IO) { App.stm.dao().clear() } }
    fun openChat(id: Long) = viewModelScope.launch(Dispatchers.IO) {
        chatId.value = id
        val s = App.stm.dao(); s.clear()
        dao.msgsOnce(id).filter { !it.text.startsWith("Welcome back") && it.options.isEmpty() }.takeLast(15)
            .forEach { s.add(Stm(role = it.role, text = it.text)) }
    }
    fun deleteChat(id: Long) = viewModelScope.launch(Dispatchers.IO) {
        dao.delChatMsgs(id); dao.delChat(id); if (chatId.value == id) { chatId.value = null; App.stm.dao().clear() }
    }
    fun deleteMsg(m: Msg) = viewModelScope.launch(Dispatchers.IO) { dao.delMsg(m.id) }

    /** Called when the user comes back to the app. Says "Welcome back" only if the last message isn't already one. */
    fun onReturn() = viewModelScope.launch(Dispatchers.IO) {
        val id = chatId.value ?: return@launch
        val last = dao.msgsOnce(id).lastOrNull() ?: return@launch
        if (last.text.startsWith("Welcome back")) return@launch
        dao.addMsg(Msg(chatId = id, role = "assistant", text = "Welcome back, ${prefs.name.value}!"))
    }

    fun attachDoc(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        try { val (n, t) = Docs.read(getApplication<android.app.Application>(), uri); docName = n; docText = t } catch (_: Exception) { docName = null }
    }
    fun attachImage(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        try {
            val bmp = android.graphics.BitmapFactory.decodeStream(getApplication<Application>().contentResolver.openInputStream(uri))
            val s = 768f / maxOf(bmp.width, bmp.height).coerceAtLeast(1)
            val sc = if (s < 1) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true) else bmp
            val o = java.io.ByteArrayOutputStream(); sc.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, o)
            image = android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP)
        } catch (_: Exception) { image = null }
    }
    fun clearAttach() { docName = null; docText = null; image = null }

    fun setBackground(uri: Uri?) = viewModelScope.launch(Dispatchers.IO) {
        if (uri == null) { prefs.bg.value = ""; return@launch }
        val f = File(getApplication<Application>().filesDir, "bg_${System.currentTimeMillis()}.jpg")
        getApplication<Application>().contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        prefs.bg.value = f.absolutePath
    }

    private fun speak(t: String) {
        if (!prefs.tts.value || !prefs.online.value) return
        if (tts == null) tts = TextToSpeech(getApplication()) { if (it == TextToSpeech.SUCCESS) { tts?.language = Locale.getDefault(); tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "d") } }
        else tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "d")
    }

    // ----- cloud / backup (export a file to Google Drive etc. through the system file picker) -----
    suspend fun export(all: Boolean): String {
        val root = JSONObject()
        val chats = JSONArray()
        val msgs = dao.allMsgs()
        for (c in dao.allChats()) chats.put(JSONObject().put("id", c.id).put("title", c.title).put("ts", c.ts).put("messages",
            JSONArray(msgs.filter { it.chatId == c.id }.map { JSONObject().put("role", it.role).put("text", it.text).put("ts", it.ts) })))
        root.put("chats", chats)
        if (all) {
            root.put("name", prefs.name.value)
            root.put("todos", JSONArray(dao.allTodos().map { JSONObject().put("text", it.text).put("done", it.done) }))
            root.put("notes", JSONArray(dao.allNotes().map { JSONObject().put("title", it.title).put("body", it.body) }))
        }
        return root.toString()
    }
    suspend fun import(s: String) {
        val r = JSONObject(s)
        val cs = r.optJSONArray("chats") ?: JSONArray()
        for (i in 0 until cs.length()) {
            val c = cs.getJSONObject(i); val id = dao.addChat(Chat(title = c.getString("title"), ts = c.optLong("ts")))
            val ms = c.getJSONArray("messages")
            for (j in 0 until ms.length()) ms.getJSONObject(j).let { dao.addMsg(Msg(chatId = id, role = it.getString("role"), text = it.getString("text"), ts = it.optLong("ts"))) }
        }
        r.optJSONArray("todos")?.let { for (i in 0 until it.length()) dao.addTodo(Todo(text = it.getJSONObject(i).getString("text"), done = it.getJSONObject(i).optBoolean("done"))) }
        r.optJSONArray("notes")?.let { for (i in 0 until it.length()) dao.addNote(Note(title = it.getJSONObject(i).getString("title"), body = it.getJSONObject(i).getString("body"))) }
    }
    fun wipeAll() = viewModelScope.launch(Dispatchers.IO) {
        App.db.clearAllTables(); Author.seed(dao); App.stm.dao().clear(); chatId.value = null
    }

    override fun onCleared() { tts?.shutdown() }
}
