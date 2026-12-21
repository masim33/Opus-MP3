package com.audiosuite.player

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract

/** Scans folders the user granted through the system folder picker (works for Opus on every Android version). */
object Scanner {
    private val EXT = setOf("mp3", "m4a", "m4b", "aac", "flac", "opus", "ogg", "oga", "wav", "mp4", "3gp", "mka", "webm")

    fun scan(ctx: Context, roots: List<String>, cache: Map<String, Track>, onCount: (Int) -> Unit): List<Track> {
        val out = ArrayList<Track>()
        for (r in roots) {
            val tree = Uri.parse(r)
            val rootId = try {
                DocumentsContract.getTreeDocumentId(tree)
            } catch (e: Exception) {
                continue
            }
            val rootName = rootId.substringAfterLast(':').substringAfterLast('/').ifEmpty { "Storage" }
            walk(ctx, tree, r, rootId, rootName, cache, out, onCount)
        }
        return out
    }

    private fun walk(
        ctx: Context, tree: Uri, rootStr: String, docId: String, rel: String,
        cache: Map<String, Track>, out: MutableList<Track>, onCount: (Int) -> Unit,
    ) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val dirs = ArrayList<Pair<String, String>>()
        val files = ArrayList<Pair<String, String>>()
        try {
            ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    if (name.startsWith(".")) continue
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        dirs.add(id to name)
                    } else if (name.substringAfterLast('.', "").lowercase() in EXT) {
                        files.add(id to name)
                    }
                }
            }
        } catch (e: Exception) {
            return
        }
        for ((id, name) in files) {
            val key = "$rel/$name"
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
            val cached = cache[key]
            if (cached != null && cached.uri == uri.toString()) {
                out.add(cached)
            } else {
                out.add(readMeta(ctx, uri, key, name, rel, rootStr))
            }
            onCount(out.size)
        }
        for ((id, name) in dirs) {
            walk(ctx, tree, rootStr, id, "$rel/$name", cache, out, onCount)
        }
    }

    private fun readMeta(ctx: Context, uri: Uri, key: String, name: String, rel: String, root: String): Track {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var dur = 0L
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uri)
            title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            album = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
        } finally {
            try {
                r.release()
            } catch (_: Exception) {
            }
        }
        val fallback = name.substringBeforeLast('.')
        return Track(
            key = key, uri = uri.toString(),
            title = if (title.isNullOrBlank()) fallback else title,
            artist = artist ?: "", album = album ?: "", durationMs = dur, folder = rel, root = root,
        )
    }
}
