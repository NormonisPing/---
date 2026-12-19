package com.example.honorpiano

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean

class UsbMidiBridge(
    private val context: Context,
    private val onStatusChange: (connected: Boolean, label: String) -> Unit,
    private val onNoteEvent: (pitch: Int, noteOn: Boolean, velocity: Int, timestampMs: Long) -> Unit
) {
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private val actionPerm = "com.example.honorpiano.USB_MIDI_PERMISSION"
    private val running = AtomicBoolean(false)
    private var conn: UsbDeviceConnection? = null
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                actionPerm -> {
                    val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                    }
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && dev != null) {
                        startReader(dev)
                    } else {
                        onStatusChange(false, "MIDI: 未授权")
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    stopReader()
                    autoConnectOrProbe()
                }
            }
        }
    }

    fun register() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(actionPerm)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        registered = true
        autoConnectOrProbe()
    }

    fun unregister() {
        stopReader()
        if (registered) {
            try { context.unregisterReceiver(receiver) } catch (_: Throwable) {}
            registered = false
        }
    }

    fun autoConnectOrProbe() {
        if (running.get()) return
        val devices = usbManager.deviceList.values.toList()
        if (devices.isEmpty()) {
            onStatusChange(false, "MIDI: 未连")
            return
        }
        val target = devices.firstOrNull { findCandidateEndpoints(it).isNotEmpty() } ?: devices.first()
        if (usbManager.hasPermission(target)) {
            startReader(target)
        } else {
            val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) target.productName ?: "钢琴" else "钢琴"
            onStatusChange(false, "MIDI: 点授权($name)")
        }
    }

    fun requestPermission() {
        val devices = usbManager.deviceList.values.toList()
        val target = devices.firstOrNull { findCandidateEndpoints(it).isNotEmpty() } ?: devices.firstOrNull()
        if (target == null) {
            onStatusChange(false, "MIDI: 无设备")
            return
        }
        if (usbManager.hasPermission(target)) {
            startReader(target)
            return
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(context, 0, Intent(actionPerm), flags)
        usbManager.requestPermission(target, pi)
    }

    private fun findCandidateEndpoints(device: UsbDevice): List<Pair<UsbInterface, UsbEndpoint>> {
        val preferred = ArrayList<Pair<UsbInterface, UsbEndpoint>>()
        val fallback = ArrayList<Pair<UsbInterface, UsbEndpoint>>()
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            for (idx in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(idx)
                val isIn = ep.direction == UsbConstants.USB_DIR_IN
                val isBulkOrInt = ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK || ep.type == UsbConstants.USB_ENDPOINT_XFER_INT
                if (isIn && isBulkOrInt) {
                    if (iface.interfaceClass == UsbConstants.USB_CLASS_AUDIO || iface.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC) {
                        preferred.add(iface to ep)
                    } else {
                        fallback.add(iface to ep)
                    }
                }
            }
        }
        return if (preferred.isNotEmpty()) preferred else fallback
    }

    private fun startReader(device: UsbDevice) {
        if (running.get()) return
        val candidates = findCandidateEndpoints(device)
        val (iface, epIn) = candidates.firstOrNull() ?: run {
            onStatusChange(false, "MIDI: 无输入端点")
            return
        }

        val opened = usbManager.openDevice(device) ?: run {
            onStatusChange(false, "MIDI: 打开失败")
            return
        }
        if (!opened.claimInterface(iface, true)) {
            opened.close()
            onStatusChange(false, "MIDI: 接口被占用")
            return
        }
        conn = opened
        running.set(true)

        val devName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) device.productName ?: "USB-MIDI" else "USB-MIDI"
        onStatusChange(true, "MIDI: 已连($devName)")

        Thread {
            val buf = ByteArray(maxOf(64, epIn.maxPacketSize))
            while (running.get()) {
                val len = opened.bulkTransfer(epIn, buf, buf.size, 100)
                if (len >= 4) {
                    var offset = 0
                    while (offset + 3 < len) {
                        val b0 = buf[offset].toInt() and 0xFF
                        val cin = b0 and 0x0F
                        val status = buf[offset + 1].toInt() and 0xFF
                        val d1 = buf[offset + 2].toInt() and 0xFF
                        val d2 = buf[offset + 3].toInt() and 0xFF
                        if (b0 != 0 && (cin == 0x08 || cin == 0x09 || (status and 0xF0) == 0x80 || (status and 0xF0) == 0x90)) {
                            val cmd = status and 0xF0
                            val now = SystemClock.elapsedRealtime()
                            if (cmd == 0x90 && d2 > 0) {
                                onNoteEvent(d1, true, d2, now)
                            } else if (cmd == 0x80 || (cmd == 0x90 && d2 == 0)) {
                                onNoteEvent(d1, false, 0, now)
                            }
                        }
                        offset += 4
                    }
                }
            }
            try {
                opened.releaseInterface(iface)
                opened.close()
            } catch (_: Throwable) {}
        }.start()
    }

    fun stopReader() {
        running.set(false)
        try { conn?.close() } catch (_: Throwable) {}
        conn = null
    }
}
