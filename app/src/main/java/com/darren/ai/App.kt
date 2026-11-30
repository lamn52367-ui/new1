package com.darren.ai

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class App : Application() {
    companion object {
        lateinit var i: App
        lateinit var prefs: Prefs
        lateinit var db: MainDb
        lateinit var stm: StmDb   // short-term memory: last 15 messages, RAM only
    }

    override fun onCreate() {
        super.onCreate()
        i = this
        prefs = Prefs(this)
        db = Room.databaseBuilder(this, MainDb::class.java, "darren.db").build()
        stm = Room.inMemoryDatabaseBuilder(this, StmDb::class.java).build()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("darren", "Darren Ai", NotificationManager.IMPORTANCE_DEFAULT))
        CoroutineScope(Dispatchers.IO).launch { Author.seed(db.dao()) }
        NudgeWorker.schedule(this, prefs.notif.value)
    }
}
