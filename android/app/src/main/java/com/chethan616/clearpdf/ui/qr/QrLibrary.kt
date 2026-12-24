package com.chethan616.clearpdf.ui.qr

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray

internal data class SavedQr(val id: Long, val name: String, val content: String, val style: QrStyle, val favorite: Boolean)
internal data class SavedDesign(val name: String, val style: QrStyle)

internal class QrLibrary private constructor(context: Context) : SQLiteOpenHelper(context, "qr-library.db", null, 1) {
    companion object {
        @Volatile private var instance: QrLibrary? = null
        fun get(context: Context): QrLibrary = instance ?: synchronized(this) {
            instance ?: QrLibrary(context.applicationContext).also { instance = it }
        }
    }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE codes(id INTEGER PRIMARY KEY, name TEXT NOT NULL, content TEXT NOT NULL, style TEXT NOT NULL, favorite INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE designs(name TEXT PRIMARY KEY, style TEXT NOT NULL)")
        db.execSQL("CREATE TABLE history(content TEXT PRIMARY KEY, last_seen INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    private fun encode(s: QrStyle) = JSONArray(listOf(s.ink, s.paper, s.rounded, s.logo, s.caption, s.frame)).toString()
    private fun decode(raw: String) = JSONArray(raw).let {
        QrStyle(it.getString(0), it.getString(1), it.getBoolean(2), it.getString(3), it.getString(4), it.getBoolean(5))
    }
    fun save(name: String, content: String, style: QrStyle) {
        require(name.isNotBlank())
        writableDatabase.insertOrThrow("codes", null, ContentValues().apply {
            put("name", name.trim()); put("content", content); put("style", encode(style))
        })
    }
    fun codes() = readableDatabase.rawQuery("SELECT id,name,content,style,favorite FROM codes ORDER BY favorite DESC,id DESC", null).use {
        buildList { while (it.moveToNext()) add(SavedQr(it.getLong(0), it.getString(1), it.getString(2), decode(it.getString(3)), it.getInt(4) != 0)) }
    }
    fun favorite(code: SavedQr) = writableDatabase.update("codes", ContentValues().apply { put("favorite", !code.favorite) }, "id=?", arrayOf(code.id.toString()))
    fun remove(id: Long) = writableDatabase.delete("codes", "id=?", arrayOf(id.toString()))
    fun saveDesign(name: String, style: QrStyle) {
        require(name.isNotBlank())
        writableDatabase.execSQL("INSERT OR REPLACE INTO designs VALUES (?,?)", arrayOf(name.trim(), encode(style)))
    }
    fun designs() = readableDatabase.rawQuery("SELECT name,style FROM designs ORDER BY name COLLATE NOCASE", null).use {
        buildList { while (it.moveToNext()) add(SavedDesign(it.getString(0), decode(it.getString(1)))) }
    }
    fun removeDesign(name: String) = writableDatabase.delete("designs", "name=?", arrayOf(name))
    fun record(content: String) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO history VALUES (?,?)", arrayOf<Any>(content, System.currentTimeMillis()))
        writableDatabase.execSQL("DELETE FROM history WHERE content NOT IN (SELECT content FROM history ORDER BY last_seen DESC LIMIT 100)")
    }
    fun history() = readableDatabase.rawQuery("SELECT content FROM history ORDER BY last_seen DESC", null).use {
        buildList { while (it.moveToNext()) add(it.getString(0)) }
    }
    fun clearHistory() = writableDatabase.delete("history", null, null)
}
