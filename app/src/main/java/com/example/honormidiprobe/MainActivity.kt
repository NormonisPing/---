package com.example.honormidiprobe

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var tvDiag: TextView
    private lateinit var tvNoteStatus: TextView
    private lateinit var pianoView: PianoKeyboardView
    private lateinit var usbManager: UsbManager

    private val actionUsbPermission = "com.example.honormidiprobe.USB_PERMISSION"
    private var readerRunning = AtomicBoolean(false)
    private var activeConnection: UsbDeviceConnection? = null
    private var targetDevice: UsbDevice? = null
    private var lastEventMs: Long = 0L

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                actionUsbPermission -> {
                    val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && dev != null) {
                        Toast.makeText(this@MainActivity, "USB 权限已授予，开始监听 MIDI", Toast.LENGTH_SHORT).show()
                        startMidiReader(dev)
                    } else {
                        Toast.makeText(this@MainActivity, "USB 权限被拒绝或取消", Toast.LENGTH_LONG).show()
                    }
                    probeUsbAndMidi()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    stopMidiReader()
                    probeUsbAndMidi()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvDiag = findViewById(R.id.tv_diag)
        tvNoteStatus = findViewById(R.id.tv_note_status)
        pianoView = findViewById(R.id.piano_view)
        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager

        findViewById<Button>(R.id.btn_scan).setOnClickListener { probeUsbAndMidi() }
        findViewById<Button>(R.id.btn_perm).setOnClickListener { requestMidiPermission() }

        val filter = IntentFilter().apply {
            addAction(actionUsbPermission)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(usbReceiver, filter)
        }

        probeUsbAndMidi()
    }

    private fun probeUsbAndMidi() {
        val hasMidiFeature = packageManager.hasSystemFeature(PackageManager.FEATURE_MIDI)
        val hasUsbHostFeature = packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
        val devices = usbManager.deviceList.values.toList()

        val sb = StringBuilder()
        sb.appendLine("1. 系统能力检测:")
        sb.appendLine("   - USB Host 支持: ${if (hasUsbHostFeature) "YES" else "NO"}")
        sb.appendLine("   - 系统 MidiManager 特性 (FEATURE_MIDI): ${if (hasMidiFeature) "YES" else "NO (需走底层 USB 直读)"}")
        sb.appendLine("2. USB 设备枚举 (共 ${devices.size} 个):")

        targetDevice = null
        if (devices.isEmpty()) {
            sb.appendLine("   - 未检测到任何 USB 设备。请确认钢琴已开机并用 USB-A/B 线连接电视。")
        } else {
            for (dev in devices) {
                val hasPerm = usbManager.hasPermission(dev)
                val productName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) dev.productName ?: "Unknown" else "Unknown"
                val midiIfaces = findMidiInterfaces(dev)
                sb.appendLine("   - [$productName] VID=${dev.vendorId} PID=${dev.productId} | 权限=${if (hasPerm) "已授权" else "未授权"} | MIDI接口数=${midiIfaces.size}")
                if (midiIfaces.isNotEmpty() && targetDevice == null) {
                    targetDevice = dev
                }
            }
            if (targetDevice == null) {
                targetDevice = devices.first()
            }
        }

        sb.appendLine("3. 监听状态: ${if (readerRunning.get()) "正在读取 USB-MIDI 数据包" else "未启动"}")
        tvDiag.text = sb.toString()

        val dev = targetDevice
        if (dev != null && usbManager.hasPermission(dev) && !readerRunning.get()) {
            startMidiReader(dev)
        }
    }

    private fun findMidiInterfaces(device: UsbDevice): List<UsbInterface> {
        val result = ArrayList<UsbInterface>()
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            val hasBulkIn = (0 until iface.endpointCount).any { idx ->
                val ep = iface.getEndpoint(idx)
                ep.direction == UsbConstants.USB_DIR_IN && ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK
            }
            if (iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO && hasBulkIn) {
                result.add(iface)
            }
        }
        return result
    }

    private fun requestMidiPermission() {
        val dev = targetDevice
        if (dev == null) {
            Toast.makeText(this, "未检测到 USB 设备，请先插线再探测", Toast.LENGTH_SHORT).show()
            return
        }
        if (usbManager.hasPermission(dev)) {
            startMidiReader(dev)
            return
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(this, 0, Intent(actionUsbPermission), flags)
        usbManager.requestPermission(dev, pi)
    }

    private fun startMidiReader(device: UsbDevice) {
        if (readerRunning.get()) return
        val conn = usbManager.openDevice(device) ?: run {
            Toast.makeText(this, "无法打开 USB 设备连接", Toast.LENGTH_LONG).show()
            return
        }
        val midiIfaces = findMidiInterfaces(device)
        val iface = midiIfaces.firstOrNull() ?: run {
            conn.close()
            Toast.makeText(this, "该 USB 设备未暴露标准 MIDI IN 接口", Toast.LENGTH_LONG).show()
            return
        }

        var epIn: UsbEndpoint? = null
        for (i in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(i)
            if (ep.direction == UsbConstants.USB_DIR_IN && ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                epIn = ep
                break
            }
        }
        if (epIn == null) {
            conn.close()
            return
        }

        if (!conn.claimInterface(iface, true)) {
            conn.close()
            Toast.makeText(this, "占用 MIDI 接口失败", Toast.LENGTH_LONG).show()
            return
        }

        activeConnection = conn
        readerRunning.set(true)

        Thread {
            val buf = ByteArray(64)
            while (readerRunning.get()) {
                val len = conn.bulkTransfer(epIn, buf, buf.size, 200)
                if (len >= 4) {
                    var offset = 0
                    while (offset + 3 < len) {
                        val b0 = buf[offset].toInt() and 0xFF
                        val status = buf[offset + 1].toInt() and 0xFF
                        val data1 = buf[offset + 2].toInt() and 0xFF
                        val data2 = buf[offset + 3].toInt() and 0xFF
                        if (b0 != 0) {
                            handleMidiMessage(status, data1, data2)
                        }
                        offset += 4
                    }
                }
            }
            try {
                conn.releaseInterface(iface)
                conn.close()
            } catch (_: Throwable) {}
        }.start()
    }

    private fun handleMidiMessage(status: Int, note: Int, velocity: Int) {
        val cmd = status and 0xF0
        val now = SystemClock.elapsedRealtime()
        val delta = if (lastEventMs > 0L) now - lastEventMs else 0L
        lastEventMs = now

        val isNoteOn = (cmd == 0x90 && velocity > 0)
        val isNoteOff = (cmd == 0x80 || (cmd == 0x90 && velocity == 0))

        if (isNoteOn || isNoteOff) {
            val noteName = midiNoteToName(note)
            runOnUiThread {
                pianoView.setNoteState(note, isNoteOn, velocity)
                if (isNoteOn) {
                    tvNoteStatus.text = "按下: $noteName (MIDI $note) | 力度: $velocity | 间隔: ${delta}ms"
                } else {
                    tvNoteStatus.text = "松开: $noteName (MIDI $note)"
                }
            }
        }
    }

    private fun midiNoteToName(note: Int): String {
        val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        val octave = (note / 12) - 1
        return "${names[note % 12]}$octave"
    }

    private fun stopMidiReader() {
        readerRunning.set(false)
        try { activeConnection?.close() } catch (_: Throwable) {}
        activeConnection = null
    }

    override fun onDestroy() {
        super.onDestroy()
        stopMidiReader()
        try { unregisterReceiver(usbReceiver) } catch (_: Throwable) {}
    }
}
