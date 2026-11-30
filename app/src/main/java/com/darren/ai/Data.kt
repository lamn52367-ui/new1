package com.darren.ai

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity data class Chat(@PrimaryKey(autoGenerate = true) val id: Long = 0, val title: String, val ts: Long = System.currentTimeMillis())
@Entity data class Msg(@PrimaryKey(autoGenerate = true) val id: Long = 0, val chatId: Long, val role: String, val text: String,
                       val options: String = "", val ts: Long = System.currentTimeMillis())
@Entity data class Todo(@PrimaryKey(autoGenerate = true) val id: Long = 0, val text: String, val done: Boolean = false)
@Entity data class Note(@PrimaryKey(autoGenerate = true) val id: Long = 0, val title: String, val body: String, val ts: Long = System.currentTimeMillis())
@Entity data class Mem(@PrimaryKey val k: String, val v: String)   // permanent memory

@Dao interface MainDao {
    @Query("SELECT * FROM Chat ORDER BY ts DESC") fun chats(): Flow<List<Chat>>
    @Query("SELECT * FROM Chat") suspend fun allChats(): List<Chat>
    @Insert suspend fun addChat(c: Chat): Long
    @Query("DELETE FROM Chat WHERE id=:id") suspend fun delChat(id: Long)
    @Query("DELETE FROM Msg WHERE chatId=:id") suspend fun delChatMsgs(id: Long)
    @Query("SELECT * FROM Msg WHERE chatId=:id ORDER BY id") fun msgs(id: Long): Flow<List<Msg>>
    @Query("SELECT * FROM Msg WHERE chatId=:id ORDER BY id") suspend fun msgsOnce(id: Long): List<Msg>
    @Query("SELECT * FROM Msg") suspend fun allMsgs(): List<Msg>
    @Insert suspend fun addMsg(m: Msg): Long
    @Update suspend fun updMsg(m: Msg)
    @Query("DELETE FROM Msg WHERE id=:id") suspend fun delMsg(id: Long)

    @Query("SELECT * FROM Todo ORDER BY done, id DESC") fun todos(): Flow<List<Todo>>
    @Query("SELECT * FROM Todo") suspend fun allTodos(): List<Todo>
    @Insert suspend fun addTodo(t: Todo)
    @Update suspend fun updTodo(t: Todo)
    @Delete suspend fun delTodo(t: Todo)

    @Query("SELECT * FROM Note ORDER BY ts DESC") fun notes(): Flow<List<Note>>
    @Query("SELECT * FROM Note") suspend fun allNotes(): List<Note>
    @Insert suspend fun addNote(n: Note)
    @Delete suspend fun delNote(n: Note)

    @Query("SELECT * FROM Mem") suspend fun mem(): List<Mem>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putMem(m: Mem)
}

@Database(entities = [Chat::class, Msg::class, Todo::class, Note::class, Mem::class], version = 1, exportSchema = false)
abstract class MainDb : RoomDatabase() { abstract fun dao(): MainDao }

@Entity data class Stm(@PrimaryKey(autoGenerate = true) val id: Long = 0, val role: String, val text: String)
@Dao interface StmDao {
    @Insert suspend fun add(s: Stm)
    @Query("SELECT * FROM Stm ORDER BY id DESC LIMIT 15") suspend fun last(): List<Stm>
    @Query("DELETE FROM Stm WHERE id NOT IN (SELECT id FROM Stm ORDER BY id DESC LIMIT 15)") suspend fun trim()
    @Query("DELETE FROM Stm") suspend fun clear()
}
@Database(entities = [Stm::class], version = 1, exportSchema = false)
abstract class StmDb : RoomDatabase() { abstract fun dao(): StmDao }

object Author {
    const val NAME = "Darren Nyabadza"
    const val EMAIL = "nyabadzadarren@gmail.com"
    const val DOB = "10 October 2004"
    suspend fun seed(d: MainDao) {
        d.putMem(Mem("author_name", NAME)); d.putMem(Mem("author_email", EMAIL))
        d.putMem(Mem("author_dob", DOB)); d.putMem(Mem("app_name", "Darren Ai"))
    }
}
