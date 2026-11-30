package com.darren.ai

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

object Llama {
    init { System.loadLibrary("darren_jni") }
    fun interface Cb { fun onToken(b: ByteArray): Boolean }
    external fun nativeLoad(path: String, nCtx: Int, threads: Int): Boolean
    external fun nativeGenerate(prompt: String, maxTok: Int, temp: Float, topP: Float, topK: Int, rep: Float, cb: Cb): Float
    external fun nativeStop()
    external fun nativeFree()
}

/** The model is fixed and bundled inside the APK (assets/model.gguf). Users cannot pick GGUFs or tune sampling.
 *  Qwen2-1.5B-Instruct Q3_K_L. Sampling = Qwen recommended values. */
object Offline {
    const val ASSET = "model.gguf"
    const val MIN_BYTES = 300_000_000L
    const val CTX = 2048
    const val TEMP = 0.7f; const val TOP_P = 0.8f; const val TOP_K = 20; const val REPEAT = 1.05f

    private var loaded = false
    private val lock = Mutex()
    private fun file(c: Context) = File(c.filesDir, "model.gguf")

    /** First launch: copy the bundled model out of the APK once (llama.cpp needs a real file), then load it. */
    suspend fun ensureReady(c: Context, status: (String) -> Unit) = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        val f = file(c)
        status("Darren Ai is getting ready...")
        if (!f.exists() || f.length() < MIN_BYTES) {
            val part = File(c.filesDir, "model.part")
            c.assets.openFd(ASSET).use { fd ->
                val total = fd.length; var done = 0L; var lastPct = -1
                fd.createInputStream().use { inp -> part.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val pct = (done * 100 / total).toInt()
                        if (pct != lastPct) { lastPct = pct; status("Darren Ai is getting ready... $pct%") }
                        ensureActive()
                    }
                } }
            }
            part.renameTo(f)
        }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        loaded = Llama.nativeLoad(f.absolutePath, CTX, threads)
        if (!loaded) error("model load failed")
    }

    /** onText gets the cumulative text. Returns mean token probability. */
    suspend fun generate(prompt: String, maxTok: Int, onText: (String) -> Unit): Float = lock.withLock {
        withContext(Dispatchers.Default) {
            val job = coroutineContext[Job]!!
            val dec = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE)
            var pending = ByteArray(0)
            val sb = StringBuilder()
            val conf = Llama.nativeGenerate(prompt, maxTok, TEMP, TOP_P, TOP_K, REPEAT) { b ->
                pending += b
                val bb = ByteBuffer.wrap(pending)
                val cb = CharBuffer.allocate(pending.size + 4)
                dec.decode(bb, cb, false); cb.flip()
                sb.append(cb)
                pending = ByteArray(bb.remaining()).also { bb.get(it) }
                onText(sb.toString())
                job.isActive
            }
            conf
        }
    }
}
