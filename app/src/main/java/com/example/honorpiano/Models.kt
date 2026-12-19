package com.example.honorpiano

data class NoteEvent(
    val startBeat: Float,
    val durationBeats: Float,
    val pitch: Int,   // MIDI pitch e.g. 60 = C4
    val hand: Int,    // 0 = 右手(橙色), 1 = 左手(蓝色)
    val finger: Int   // 1~5 指法
)

data class Song(
    val id: String,
    val cat: String,  // "classic", "douyin", "custom"
    val num: Int,
    val title: String,
    val artist: String,
    val key: String,
    val bpm: Int,
    val notes: List<NoteEvent>
)
