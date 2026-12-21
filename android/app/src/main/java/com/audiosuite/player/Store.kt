package com.audiosuite.player

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** key = stable relative path ("Folder/Sub/file.opus"), identical across phones, used for backups. */
data class Track(
    val key: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val folder: String,
    val root: String,
)

data class Playlist(val id: String, val name: String, val keys: List<String>)

data class Bookmark(val id: String, val key: String, val posMs: Long, val note: String, val created: Long)

fun naturalCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]
        val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            var si = i
            while (si < a.length && a[si] == '0') si++
            var sj = j
            while (sj < b.length && b[sj] == '0') sj++
            var ei = si
            while (ei < a.length && a[ei].isDigit()) ei++
            var ej = sj
            while (ej < b.length && b[ej].isDigit()) ej++
            val la = ei - si
            val lb = ej - sj
            if (la != lb) return la.compareTo(lb)
            val c = a.substring(si, ei).compareTo(b.substring(sj, ej))
            if (c != 0) return c
            i = ei
            j = ej
        } else {
            val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
            if (c != 0) return c
            i++
            j++
        }
    }
    return (a.length - i).compareTo(b.length - j)
}

object Store {
    private var dir: File? = null
    private var trackMap: Map<String, Track> = emptyMap()

    var folders by mutableStateOf(listOf<String>())
    var tracks by mutableStateOf(listOf<Track>())
    var playlists by mutableStateOf(listOf<Playlist>())
    var favorites by mutableStateOf(setOf<String>())
    var played by mutableStateOf(setOf<String>())
    var bookmarks by mutableStateOf(listOf<Bookmark>())
    var positions by mutableStateOf(mapOf<String, Long>())

    var theme by mutableStateOf("system") // system | dark | light
    var skipSilence by mutableStateOf(false)
    var speed by mutableStateOf(1f)
    var repeatMode by mutableStateOf(0) // 0 off, 1 all, 2 one
    var shuffle by mutableStateOf(false)
    var eqEnabled by mutableStateOf(false)
    var eqLevels by mutableStateOf(listOf<Int>())
    var bass by mutableStateOf(0)

    var scanning by mutableStateOf(false)
    var scanCount by mutableStateOf(0)

    fun byKey(key: String): Track? = trackMap[key]

    fun init(ctx: Context) {
        dir = ctx.filesDir
        load()
    }

    // ------------------------------------------------------------------ persistence
    private fun read(name: String): JSONObject? = try {
        val f = File(dir, name)
        if (f.exists()) JSONObject(f.readText()) else null
    } catch (e: Exception) {
        null
    }

    private fun write(name: String, o: JSONObject) {
        try {
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(File(dir, name))
        } catch (_: Exception) {
        }
    }

    private fun strList(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }

    private fun load() {
        read("library.json")?.let { j ->
            val a = j.optJSONArray("tracks") ?: JSONArray()
            tracks = (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Track(
                    o.getString("key"), o.getString("uri"), o.optString("title"), o.optString("artist"),
                    o.optString("album"), o.optLong("dur"), o.optString("folder"), o.optString("root"),
                )
            }
            trackMap = tracks.associateBy { it.key }
        }
        read("user.json")?.let { j ->
            folders = strList(j.optJSONArray("folders"))
            mergeUser(j, replace = true)
            j.optJSONObject("settings")?.let { s ->
                theme = s.optString("theme", "system")
                skipSilence = s.optBoolean("skipSilence", false)
                speed = s.optDouble("speed", 1.0).toFloat()
                repeatMode = s.optInt("repeat", 0)
                shuffle = s.optBoolean("shuffle", false)
                eqEnabled = s.optBoolean("eqEnabled", false)
                bass = s.optInt("bass", 0)
                eqLevels = (s.optJSONArray("eqLevels") ?: JSONArray()).let { a -> (0 until a.length()).map { a.getInt(it) } }
            }
        }
    }

    private fun userData(): JSONObject = JSONObject().apply {
        put("playlists", JSONArray().also { a ->
            playlists.forEach { p ->
                a.put(JSONObject().put("id", p.id).put("name", p.name).put("keys", JSONArray(p.keys)))
            }
        })
        put("favorites", JSONArray(favorites.toList()))
        put("played", JSONArray(played.toList()))
        put("bookmarks", JSONArray().also { a ->
            bookmarks.forEach { b ->
                a.put(
                    JSONObject().put("id", b.id).put("key", b.key).put("pos", b.posMs)
                        .put("note", b.note).put("created", b.created)
                )
            }
        })
        put("positions", JSONObject().also { o -> positions.forEach { (k, v) -> o.put(k, v) } })
    }

    /** Reads playlists/favorites/played/bookmarks/positions. replace=false merges (used for restore). */
    private fun mergeUser(j: JSONObject, replace: Boolean) {
        val pls = j.optJSONArray("playlists") ?: JSONArray()
        val inPl = (0 until pls.length()).map {
            val o = pls.getJSONObject(it)
            Playlist(o.optString("id", UUID.randomUUID().toString()), o.optString("name"), strList(o.optJSONArray("keys")))
        }
        val inFav = strList(j.optJSONArray("favorites")).toSet()
        val inPlayed = strList(j.optJSONArray("played")).toSet()
        val bms = j.optJSONArray("bookmarks") ?: JSONArray()
        val inBm = (0 until bms.length()).map {
            val o = bms.getJSONObject(it)
            Bookmark(o.optString("id", UUID.randomUUID().toString()), o.optString("key"), o.optLong("pos"), o.optString("note"), o.optLong("created"))
        }
        val inPos = HashMap<String, Long>()
        j.optJSONObject("positions")?.let { o -> o.keys().forEach { k -> inPos[k] = o.optLong(k) } }

        if (replace) {
            playlists = inPl; favorites = inFav; played = inPlayed; bookmarks = inBm; positions = inPos
        } else {
            val merged = playlists.toMutableList()
            for (p in inPl) {
                val i = merged.indexOfFirst { it.name.equals(p.name, true) }
                if (i < 0) merged.add(p.copy(id = UUID.randomUUID().toString()))
                else merged[i] = merged[i].copy(keys = (merged[i].keys + p.keys).distinct())
            }
            playlists = merged
            favorites = favorites + inFav
            played = played + inPlayed
            val have = bookmarks.map { Triple(it.key, it.posMs, it.note) }.toSet()
            bookmarks = bookmarks + inBm.filter { Triple(it.key, it.posMs, it.note) !in have }
            positions = inPos + positions // keep this phone's newer positions
        }
    }

    fun save() {
        val j = userData()
        j.put("folders", JSONArray(folders))
        j.put("settings", JSONObject().apply {
            put("theme", theme); put("skipSilence", skipSilence); put("speed", speed.toDouble())
            put("repeat", repeatMode); put("shuffle", shuffle); put("eqEnabled", eqEnabled)
            put("bass", bass); put("eqLevels", JSONArray(eqLevels))
        })
        write("user.json", j)
    }

    private fun saveLibrary() {
        write("library.json", JSONObject().put("tracks", JSONArray().also { a ->
            tracks.forEach { t ->
                a.put(
                    JSONObject().put("key", t.key).put("uri", t.uri).put("title", t.title).put("artist", t.artist)
                        .put("album", t.album).put("dur", t.durationMs).put("folder", t.folder).put("root", t.root)
                )
            }
        }))
    }

    fun exportBackup(): String = userData().put("version", 1).put("app", "audio-player").toString(2)

    /** Returns true when the text was a valid backup. */
    fun importBackup(text: String): Boolean = try {
        mergeUser(JSONObject(text), replace = false)
        save()
        true
    } catch (e: Exception) {
        false
    }

    // ------------------------------------------------------------------ library
    fun replaceTracks(list: List<Track>) {
        tracks = list.sortedWith { a, b -> naturalCompare(a.key, b.key) }
        trackMap = tracks.associateBy { it.key }
        saveLibrary()
    }

    fun addFolder(uri: String) {
        if (uri !in folders) {
            folders = folders + uri
            save()
        }
    }

    fun removeFolder(uri: String) {
        folders = folders - uri
        replaceTracks(tracks.filter { it.root != uri })
        save()
    }

    // ------------------------------------------------------------------ user data
    fun toggleFavorite(key: String) {
        favorites = if (key in favorites) favorites - key else favorites + key
        save()
    }

    fun markPlayed(key: String) {
        if (key !in played) {
            played = played + key
            save()
        }
    }

    fun setPosition(key: String, pos: Long) {
        positions = if (pos <= 0L) positions - key else positions + (key to pos)
        save()
    }

    fun createPlaylist(name: String): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim().ifEmpty { "Playlist" }, emptyList())
        playlists = playlists + p
        save()
        return p
    }

    fun deletePlaylist(id: String) {
        playlists = playlists.filter { it.id != id }
        save()
    }

    fun addToPlaylist(id: String, key: String) {
        playlists = playlists.map { if (it.id == id && key !in it.keys) it.copy(keys = it.keys + key) else it }
        save()
    }

    fun removeFromPlaylist(id: String, key: String) {
        playlists = playlists.map { if (it.id == id) it.copy(keys = it.keys - key) else it }
        save()
    }

    fun addBookmark(key: String, posMs: Long, note: String) {
        bookmarks = bookmarks + Bookmark(UUID.randomUUID().toString(), key, posMs, note.trim(), System.currentTimeMillis())
        save()
    }

    fun deleteBookmark(id: String) {
        bookmarks = bookmarks.filter { it.id != id }
        save()
    }
}
