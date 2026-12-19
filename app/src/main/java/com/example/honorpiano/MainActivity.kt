package com.example.honorpiano

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : AppCompatActivity() {

    private lateinit var tvRemoteTip: TextView
    private lateinit var lvSongs: ListView
    private lateinit var btnClassic: Button
    private lateinit var btnDouyin: Button
    private lateinit var btnCustom: Button

    private var remoteServer: PianoRemoteServer? = null
    private var currentTab = "classic"
    private var currentList: List<Song> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvRemoteTip = findViewById(R.id.tv_remote_tip)
        lvSongs = findViewById(R.id.lv_songs)
        btnClassic = findViewById(R.id.btn_tab_classic)
        btnDouyin = findViewById(R.id.btn_tab_douyin)
        btnCustom = findViewById(R.id.btn_tab_custom)

        val ip = getLocalIpAddress() ?: "127.0.0.1"
        tvRemoteTip.text = "手机浏览器打开 http://$ip:8899 可点歌/上传MIDI · 遥控器移动显金色边框"

        btnClassic.setOnClickListener { switchTab("classic") }
        btnDouyin.setOnClickListener { switchTab("douyin") }
        btnCustom.setOnClickListener { switchTab("custom") }

        lvSongs.setOnItemClickListener { _, _, position, _ ->
            lvSongs.setItemChecked(position, true)
            currentList.getOrNull(position)?.let { openPlayer(it) }
        }

        switchTab("classic")

        remoteServer = PianoRemoteServer(
            context = this,
            port = 8899,
            onPlaySong = { song -> runOnUiThread { openPlayer(song) } },
            onLibraryChanged = { runOnUiThread { if (currentTab == "custom") switchTab("custom") } }
        ).also { it.start() }
    }

    private fun switchTab(tab: String) {
        currentTab = tab
        btnClassic.isSelected = (tab == "classic")
        btnDouyin.isSelected = (tab == "douyin")
        btnCustom.isSelected = (tab == "custom")

        val allBuiltIn = SongRepository.getAllBuiltInSongs(this)
        currentList = when (tab) {
            "classic" -> allBuiltIn.filter { it.cat == "classic" }
            "douyin" -> allBuiltIn.filter { it.cat == "douyin" }
            else -> SongRepository.getCustomSongs(this)
        }

        if (tab == "custom" && currentList.isEmpty()) {
            Toast.makeText(this, "暂无自传曲谱，可用手机打开上方网址上传 .mid 文件", Toast.LENGTH_LONG).show()
        }

        val adapter = object : ArrayAdapter<Song>(this, android.R.layout.simple_list_item_2, currentList) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(24, 18, 24, 18)
                    setBackgroundResource(R.drawable.tv_row_bg)
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                }
                row.removeAllViews()
                val item = currentList[position]

                val leftTv = TextView(context).apply {
                    text = "▶ ${item.num}.  ${item.title}"
                    textSize = 20f
                    setTextColor(Color.WHITE)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val rightTv = TextView(context).apply {
                    text = "${item.artist}  |  ${item.key}  |  ${item.bpm} BPM"
                    textSize = 15f
                    setTextColor(Color.parseColor("#E2E8F0"))
                }
                row.addView(leftTv)
                row.addView(rightTv)
                return row
            }
        }
        lvSongs.adapter = adapter
        if (currentList.isNotEmpty()) {
            lvSongs.post {
                lvSongs.setSelection(0)
                lvSongs.setItemChecked(0, true)
            }
        }
    }

    private fun openPlayer(song: Song) {
        val intent = Intent(this, PlayActivity::class.java).apply { putExtra("song_id", song.id) }
        startActivity(intent)
    }

    private fun getLocalIpAddress(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isLoopback || !iface.isUp) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) return addr.hostAddress
                }
            }
            null
        } catch (_: Throwable) { null }
    }

    override fun onDestroy() {
        super.onDestroy()
        remoteServer?.stop()
    }
}
