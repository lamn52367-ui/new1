package com.darren.ai

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf

class SPref<T : Any>(private val sp: SharedPreferences, private val key: String, private val def: T) {
    private val st = mutableStateOf(read())

    @Suppress("UNCHECKED_CAST")
    private fun read(): T = when (def) {
        is Int -> sp.getInt(key, def) as T
        is Boolean -> sp.getBoolean(key, def) as T
        else -> sp.getString(key, def as String) as T
    }

    var value: T
        get() = st.value
        set(v) {
            st.value = v
            val e = sp.edit()
            when (v) { is Int -> e.putInt(key, v); is Boolean -> e.putBoolean(key, v); else -> e.putString(key, v as String) }
            e.apply()
        }
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("darren", 0)
    val name = SPref(sp, "name", "")
    val terms = SPref(sp, "terms", false)
    val theme = SPref(sp, "theme", 0)
    val dark = SPref(sp, "dark", 0)            // 0 system, 1 light, 2 dark
    val personality = SPref(sp, "pers", 2)     // 0 emotional, 1 concise, 2 friendly
    val bg = SPref(sp, "bg", "")
    val online = SPref(sp, "online", false)
    val tts = SPref(sp, "tts", false)
    val notif = SPref(sp, "notif", false)
}
