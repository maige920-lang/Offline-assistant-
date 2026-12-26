package com.example.offlineassistant

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.media.AudioManager
import android.net.Uri
import android.provider.MediaStore

/** Local media queries and basic media-session key control. Requires READ_MEDIA_AUDIO on Android 13+
 * or READ_EXTERNAL_STORAGE on older Android versions for library search. */
class MediaHelper(private val context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)

    fun playPause() = sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
    fun next() = sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
    fun previous() = sendMediaKey(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    private fun sendMediaKey(keyCode: Int) {
        val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode)
        val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode)
        audioManager.dispatchMediaKeyEvent(down)
        audioManager.dispatchMediaKeyEvent(up)
    }

    /** Searches indexed local audio by title or artist and returns matching content URIs. */
    fun searchLocalAudio(query: String, limit: Int = 20): List<LocalTrack> {
        if (query.isBlank()) return emptyList()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND (" +
            "${MediaStore.Audio.Media.TITLE} LIKE ? OR ${MediaStore.Audio.Media.ARTIST} LIKE ?)"
        val term = "%${query.replace("%", "\\%").replace("_", "\\_")}%"
        val results = mutableListOf<LocalTrack>()
        val sort = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
        context.contentResolver.query(collection, projection, selection, arrayOf(term, term), sort)
            ?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                while (cursor.moveToNext() && results.size < limit.coerceIn(1, 100)) {
                    val id = cursor.getLong(idCol)
                    results += LocalTrack(
                        ContentUris.withAppendedId(collection, id),
                        cursor.getString(titleCol).orEmpty(),
                        cursor.getString(artistCol).orEmpty()
                    )
                }
            }
        return results
    }

    /** Opens the selected local audio URI in the user's installed media player. */
    fun openTrack(track: LocalTrack): Result<Unit> = runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(track.uri, "audio/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        check(intent.resolveActivity(context.packageManager) != null) { "No app can play this audio." }
        context.startActivity(intent)
    }

    fun setStreamVolumePercent(stream: Stream, percent: Int): Result<Int> = runCatching {
        val target = percent.coerceIn(0, 100)
        val audioStream = when (stream) {
            Stream.MEDIA -> AudioManager.STREAM_MUSIC
            Stream.RING -> AudioManager.STREAM_RING
            Stream.ALARM -> AudioManager.STREAM_ALARM
        }
        val max = audioManager.getStreamMaxVolume(audioStream)
        val value = ((max * target) / 100.0).toInt().coerceIn(0, max)
        audioManager.setStreamVolume(audioStream, value, 0)
        value
    }

    data class LocalTrack(val uri: Uri, val title: String, val artist: String)
    enum class Stream { MEDIA, RING, ALARM }
}
