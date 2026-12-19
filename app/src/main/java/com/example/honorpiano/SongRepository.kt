package com.example.honorpiano

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object SongRepository {

    private var cachedBuiltIn: List<Song>? = null

    fun getAllBuiltInSongs(context: Context): List<Song> {
        cachedBuiltIn?.let { return it }
        val raw = context.assets.open("songs_200.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val list = parseSongArray(JSONArray(raw))
        cachedBuiltIn = list
        return list
    }

    fun getCustomSongs(context: Context): List<Song> {
        val dir = File(context.filesDir, "custom_songs")
        if (!dir.exists()) return emptyList()
        val result = mutableListOf<Song>()
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.forEachIndexed { idx, f ->
            try {
                val obj = JSONObject(f.readText(Charsets.UTF_8))
                result.add(parseSongObj(obj, idx + 1, "custom"))
            } catch (_: Throwable) {}
        }
        return result
    }

    fun saveCustomJsonSong(context: Context, jsonStr: String): Song {
        val obj = JSONObject(jsonStr)
        val song = parseSongObj(obj, 1, "custom")
        val dir = File(context.filesDir, "custom_songs").apply { if (!exists()) mkdirs() }
        File(dir, "custom_${System.currentTimeMillis()}.json").writeText(jsonStr, Charsets.UTF_8)
        return song
    }

    /**
     * 解析标准 MIDI (.mid) 二进制文件，提取音符轨、自动分左右手(以中央C=60为界)并生成指法提示
     */
    fun saveCustomMidiFile(context: Context, title: String, midiBytes: ByteArray): Song {
        val notes = SimpleMidiParser.parse(midiBytes)
        if (notes.isEmpty()) throw RuntimeException("MIDI 文件中未解析出有效音符")

        val notesArr = JSONArray()
        for (n in notes) {
            notesArr.put(
                JSONObject()
                    .put("t", n.startBeat)
                    .put("d", n.durationBeats)
                    .put("p", n.pitch)
                    .put("h", n.hand)
                    .put("f", n.finger)
            )
        }
        val obj = JSONObject()
            .put("id", "custom_${System.currentTimeMillis()}")
            .put("cat", "custom")
            .put("num", 1)
            .put("title", title.ifEmpty { "自传MIDI曲目" })
            .put("artist", "MIDI导入")
            .put("key", "自动识别")
            .put("bpm", 100)
            .put("notes", notesArr)

        return saveCustomJsonSong(context, obj.toString())
    }

    private fun parseSongArray(arr: JSONArray): List<Song> {
        val list = ArrayList<Song>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(parseSongObj(obj, obj.optInt("num", i + 1), obj.optString("cat", "classic")))
        }
        return list
    }

    private fun parseSongObj(obj: JSONObject, defaultNum: Int, defaultCat: String): Song {
        val notesArr = obj.optJSONArray("notes") ?: JSONArray()
        val notes = ArrayList<NoteEvent>(notesArr.length())
        for (j in 0 until notesArr.length()) {
            val n = notesArr.getJSONObject(j)
            notes.add(
                NoteEvent(
                    startBeat = n.optDouble("t", 1.0).toFloat(),
                    durationBeats = n.optDouble("d", 0.5).toFloat(),
                    pitch = n.optInt("p", 60),
                    hand = n.optInt("h", 0),
                    finger = n.optInt("f", 1)
                )
            )
        }
        return Song(
            id = obj.optString("id", "song_$defaultNum"),
            cat = obj.optString("cat", defaultCat),
            num = obj.optInt("num", defaultNum),
            title = obj.optString("title", "未命名曲目"),
            artist = obj.optString("artist", ""),
            key = obj.optString("key", "C大调"),
            bpm = obj.optInt("bpm", 100),
            notes = notes
        )
    }
}
