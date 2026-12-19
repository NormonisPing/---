package com.example.honorpiano

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean

class PianoRemoteServer(
    private val context: Context,
    private val port: Int = 8899,
    private val onPlaySong: (Song) -> Unit,
    private val onLibraryChanged: () -> Unit
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        Thread {
            try {
                val server = ServerSocket(port)
                serverSocket = server
                while (running.get()) {
                    val client = server.accept()
                    Thread { handleClient(client) }.start()
                }
            } catch (_: Throwable) {}
        }.start()
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Throwable) {}
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 15000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            val headerBytes = ArrayList<Byte>()
            var b: Int
            var endSeq = 0
            while (input.read().also { b = it } != -1) {
                headerBytes.add(b.toByte())
                endSeq = when {
                    endSeq == 0 && b == 13 -> 1
                    endSeq == 1 && b == 10 -> 2
                    endSeq == 2 && b == 13 -> 3
                    endSeq == 3 && b == 10 -> 4
                    else -> 0
                }
                if (endSeq == 4) break
            }
            if (headerBytes.isEmpty()) return

            val lines = String(headerBytes.toByteArray(), Charsets.UTF_8).split("\r\n")
            val parts = (lines.firstOrNull() ?: return).split(" ")
            val method = parts.getOrNull(0) ?: "GET"
            val path = parts.getOrNull(1) ?: "/"

            var contentLength = 0
            var songNameHeader = "自传MIDI"
            for (line in lines.drop(1)) {
                if (line.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                } else if (line.startsWith("X-Song-Name:", ignoreCase = true)) {
                    songNameHeader = URLDecoder.decode(line.substringAfter(":").trim(), "UTF-8")
                }
            }

            val rawBody = if (contentLength > 0) {
                val baos = ByteArrayOutputStream(contentLength)
                val buf = ByteArray(4096)
                var read = 0
                while (read < contentLength) {
                    val n = input.read(buf, 0, minOf(buf.size, contentLength - read))
                    if (n <= 0) break
                    baos.write(buf, 0, n)
                    read += n
                }
                baos.toByteArray()
            } else ByteArray(0)

            when {
                method == "GET" && path == "/" -> sendResp(output, "text/html; charset=utf-8", buildHtml())
                method == "POST" && path == "/api/play" -> {
                    val id = JSONObject(String(rawBody, Charsets.UTF_8)).optString("id")
                    val all = SongRepository.getCustomSongs(context) + SongRepository.getAllBuiltInSongs(context)
                    val target = all.find { it.id == id }
                    if (target != null) {
                        onPlaySong(target)
                        sendResp(output, "application/json; charset=utf-8", JSONObject().put("ok", true).put("msg", "电视已开始播放：${target.title}").toString())
                    } else {
                        sendResp(output, "application/json; charset=utf-8", JSONObject().put("ok", false).put("msg", "未找到该曲目").toString())
                    }
                }
                method == "POST" && path == "/api/upload_midi" -> {
                    val res = try {
                        val s = SongRepository.saveCustomMidiFile(context, songNameHeader, rawBody)
                        onLibraryChanged()
                        onPlaySong(s)
                        JSONObject().put("ok", true).put("msg", "MIDI 上传成功并已推送到电视：${s.title}")
                    } catch (t: Throwable) {
                        JSONObject().put("ok", false).put("msg", "MIDI 解析失败：${t.message}")
                    }
                    sendResp(output, "application/json; charset=utf-8", res.toString())
                }
                else -> sendResp(output, "text/plain; charset=utf-8", "Not Found", "404 Not Found")
            }
        } catch (_: Throwable) {
        } finally {
            try { socket.close() } catch (_: Throwable) {}
        }
    }

    private fun sendResp(output: OutputStream, type: String, body: String, status: String = "200 OK") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun buildHtml(): String {
        val songs = SongRepository.getAllBuiltInSongs(context)
        val listHtml = buildString {
            for (s in songs) {
                val badge = if (s.cat == "classic") "经典" else "抖音"
                append("""<div class="song-row" data-search="${s.title} ${s.artist} $badge">
                  <div>
                    <span class="tag">$badge #${s.num}</span>
                    <b>${s.title}</b>
                    <div style="font-size:12px;color:#8b949e;">${s.artist} · ${s.key} · ${s.bpm} BPM</div>
                  </div>
                  <button class="play-btn" onclick="playSong('${s.id}')">电视弹奏</button>
                </div>""")
            }
        }
        return """<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>荣耀钢琴课堂 · 手机点歌台</title>
<style>
  body { font-family: -apple-system, sans-serif; background: #0b0f19; color: #f8fafc; margin: 0; padding: 16px; }
  .card { max-width: 680px; margin: 0 auto; background: #161b22; border-radius: 12px; padding: 18px; }
  input[type=text] { width: 100%; box-sizing: border-box; background: #0d1117; color: #fff; border: 1px solid #30363d; border-radius: 8px; padding: 12px; font-size: 15px; margin-top: 8px; }
  .song-row { display: flex; justify-content: space-between; align-items: center; padding: 10px 12px; background: #0d1117; border-radius: 8px; margin-top: 8px; border: 1px solid #21262d; }
  .tag { background: #1e293b; color: #7dd3fc; font-size: 11px; padding: 2px 6px; border-radius: 4px; margin-right: 6px; }
  .play-btn { background: #f97316; color: #fff; border: none; border-radius: 6px; padding: 8px 14px; font-weight: bold; cursor: pointer; white-space: nowrap; }
  .msg { padding: 10px; border-radius: 8px; margin-bottom: 12px; display: none; }
</style>
</head>
<body>
<div class="card">
  <h2 style="margin-top:0;">荣耀钢琴课堂 · 200首手机点歌台</h2>
  <div id="msg" class="msg"></div>

  <div style="background:#0d1117;padding:12px;border-radius:8px;border:1px solid #30363d;margin-bottom:16px;">
    <div style="font-size:14px;font-weight:bold;margin-bottom:6px;">上传自定义 .mid 钢琴曲文件到电视</div>
    <input type="file" id="midiFile" accept=".mid,.midi" onchange="uploadMidi()">
  </div>

  <input id="kw" type="text" placeholder="搜索 200 首曲库（如：小星星 / 孤勇者 / 晴天 / 梦中的婚礼）" oninput="filterSongs()">
  <div id="list" style="max-height: 62vh; overflow-y: auto; margin-top: 8px;">
    $listHtml
  </div>
</div>
<script>
function showMsg(ok, text) {
  const el = document.getElementById('msg');
  el.style.display = 'block';
  el.style.background = ok ? '#166534' : '#991b1b';
  el.innerText = text;
}
function filterSongs() {
  const kw = document.getElementById('kw').value.trim().toLowerCase();
  document.querySelectorAll('.song-row').forEach(row => {
    const text = row.getAttribute('data-search').toLowerCase();
    row.style.display = text.includes(kw) ? 'flex' : 'none';
  });
}
async function playSong(id) {
  const res = await fetch('/api/play', {
    method: 'POST',
    headers: {'Content-Type': 'application/json'},
    body: JSON.stringify({ id })
  });
  const d = await res.json();
  showMsg(d.ok, d.msg);
}
async function uploadMidi() {
  const f = document.getElementById('midiFile').files[0];
  if (!f) return;
  showMsg(true, '正在上传并解析 MIDI...');
  const buf = await f.arrayBuffer();
  const res = await fetch('/api/upload_midi', {
    method: 'POST',
    headers: { 'X-Song-Name': encodeURIComponent(f.name.replace(/\.(mid|midi)$/i, '')) },
    body: buf
  });
  const d = await res.json();
  showMsg(d.ok, d.msg);
}
</script>
</body>
</html>"""
    }
}
