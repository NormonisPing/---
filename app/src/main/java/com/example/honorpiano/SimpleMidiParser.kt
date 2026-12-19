package com.example.honorpiano

/**
 * 轻量级标准 SMF (.mid) 解析器，支持 Format 0 / Format 1 多音轨提取
 */
object SimpleMidiParser {

    fun parse(data: ByteArray): List<NoteEvent> {
        if (data.size < 14 || String(data, 0, 4) != "MThd") {
            throw RuntimeException("无效的 MIDI 文件头")
        }
        val division = ((data[12].toInt() and 0xFF) shl 8) or (data[13].toInt() and 0xFF)
        val ticksPerBeat = if ((division and 0x8000) == 0 && division > 0) division else 480

        var pos = 8 + readInt32(data, 4)
        val result = mutableListOf<NoteEvent>()

        while (pos + 8 <= data.size) {
            val chunkId = String(data, pos, 4)
            val chunkLen = readInt32(data, pos + 4)
            val trackStart = pos + 8
            val trackEnd = (trackStart + chunkLen).coerceAtMost(data.size)

            if (chunkId == "MTrk") {
                parseTrack(data, trackStart, trackEnd, ticksPerBeat, result)
            }
            pos = trackEnd
        }

        result.sortBy { it.startBeat }
        return result
    }

    private fun parseTrack(
        data: ByteArray,
        start: Int,
        end: Int,
        ticksPerBeat: Int,
        out: MutableList<NoteEvent>
    ) {
        var idx = start
        var absTicks = 0L
        var runningStatus = 0
        val activeStartTicks = HashMap<Int, Long>()

        while (idx < end) {
            val (delta, nextIdx) = readVarLen(data, idx, end)
            idx = nextIdx
            absTicks += delta
            if (idx >= end) break

            var status = data[idx].toInt() and 0xFF
            if (status < 0x80) {
                status = runningStatus
            } else {
                idx++
                if (status < 0xF0) runningStatus = status
            }

            val cmd = status and 0xF0
            when {
                cmd == 0x90 || cmd == 0x80 -> {
                    if (idx + 1 >= end) break
                    val note = data[idx].toInt() and 0x7F
                    val vel = data[idx + 1].toInt() and 0x7F
                    idx += 2

                    if (cmd == 0x90 && vel > 0) {
                        activeStartTicks[note] = absTicks
                    } else {
                        val st = activeStartTicks.remove(note)
                        if (st != null) {
                            val startBeat = (st.toFloat() / ticksPerBeat) + 1.0f
                            val durBeat = ((absTicks - st).toFloat() / ticksPerBeat).coerceIn(0.2f, 4.0f)
                            val hand = if (note >= 60) 0 else 1
                            val finger = ((note % 5) + 1)
                            out.add(NoteEvent(startBeat, durBeat, note, hand, finger))
                        }
                    }
                }
                cmd == 0xA0 || cmd == 0xB0 || cmd == 0xE0 -> idx += 2
                cmd == 0xC0 || cmd == 0xD0 -> idx += 1
                status == 0xFF -> {
                    if (idx >= end) break
                    idx++ // meta type
                    val (len, afterLen) = readVarLen(data, idx, end)
                    idx = afterLen + len
                }
                status == 0xF0 || status == 0xF7 -> {
                    val (len, afterLen) = readVarLen(data, idx, end)
                    idx = afterLen + len
                }
                else -> idx++
            }
        }
    }

    private fun readInt32(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)
    }

    private fun readVarLen(data: ByteArray, start: Int, end: Int): Pair<Int, Int> {
        var value = 0
        var idx = start
        while (idx < end) {
            val b = data[idx++].toInt() and 0xFF
            value = (value shl 7) or (b and 0x7F)
            if ((b and 0x80) == 0) break
        }
        return value to idx
    }
}
