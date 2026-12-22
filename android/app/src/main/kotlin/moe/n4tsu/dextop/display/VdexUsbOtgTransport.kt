package moe.n4tsu.dextop.display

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
import android.util.Log
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct Android-to-Android USB OTG transport using Android Open Accessory (AOA 1.0/2.0).
 *
 * When a Display device is connected via USB-C / OTG cable to the Vdex Host:
 * 1. Host requests UsbManager permission for attached non-HID/non-hub USB devices.
 * 2. Host queries AOA protocol version (control request 51), sends Vdex accessory
 *    identity strings (control request 52), and switches the phone into AOA mode (53).
 * 3. Phone re-enumerates as Google AOA (VID 0x18D1 / PID 0x2D00..0x2D05) and prompts
 *    the user on the phone to open Vdex Display.
 * 4. Host requests permission for the re-enumerated AOA device if needed and opens
 *    its bulk IN/OUT endpoints for zero-Wi-Fi streaming.
 */
object VdexUsbOtgTransport {
    private const val TAG = "VdexUsbOtg"
    const val ACTION_USB_PERMISSION = "com.varifocal.vdex.USB_OTG_PERMISSION"

    const val AOA_VENDOR_ID = 0x18D1
    const val AOA_PID_MIN = 0x2D00
    const val AOA_PID_MAX = 0x2D05

    const val AOA_GET_PROTOCOL = 51
    const val AOA_SEND_STRING = 52
    const val AOA_START = 53

    const val MANUFACTURER = "Vdex"
    const val MODEL = "VdexDisplay"
    const val DESCRIPTION = "Vdex USB OTG Secondary Display"
    const val VERSION = "1.0"
    const val URI = "https://github.com/varifocal/Vdex"
    const val SERIAL = "VDEX-OTG-01"

    private const val PERMISSION_THROTTLE_MS = 15_000L
    private val permissionRequestedAt = ConcurrentHashMap<String, Long>()
    private val aoaAttemptedAt = ConcurrentHashMap<String, Long>()

    @Volatile
    private var permissionReceiver: BroadcastReceiver? = null

    fun isAccessoryModeDevice(vendorId: Int, productId: Int): Boolean =
        vendorId == AOA_VENDOR_ID && productId in AOA_PID_MIN..AOA_PID_MAX

    /**
     * Skip USB hubs, keyboards, mice, audio interfaces, and printers so we never
     * spam permission prompts for the user's desktop peripherals.
     */
    fun isLikelyHostPeripheral(device: UsbDevice): Boolean {
        if (isAccessoryModeDevice(device.vendorId, device.productId)) return false
        if (device.deviceClass == UsbConstants.USB_CLASS_HUB) return true
        if (device.interfaceCount == 0) return false
        var allPeripheral = true
        for (i in 0 until device.interfaceCount) {
            val cls = device.getInterface(i).interfaceClass
            val isPeripheral = cls == UsbConstants.USB_CLASS_HID ||
                cls == UsbConstants.USB_CLASS_HUB ||
                cls == UsbConstants.USB_CLASS_AUDIO ||
                cls == UsbConstants.USB_CLASS_PRINTER ||
                cls == UsbConstants.USB_CLASS_MASS_STORAGE
            if (!isPeripheral) {
                allPeripheral = false
                break
            }
        }
        return allPeripheral
    }

    fun registerPermissionReceiver(context: Context) {
        if (permissionReceiver != null) return
        val appCtx = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != ACTION_USB_PERMISSION) return
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                if (device != null) {
                    Log.i(TAG, "USB permission ${if (granted) "granted" else "denied"} for ${device.deviceName}")
                    if (granted) {
                        permissionRequestedAt.remove(device.deviceName)
                        aoaAttemptedAt.remove(device.deviceName)
                    }
                }
            }
        }
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appCtx.registerReceiver(receiver, filter)
            }
            permissionReceiver = receiver
        }
    }

    fun unregisterPermissionReceiver(context: Context) {
        val receiver = permissionReceiver ?: return
        permissionReceiver = null
        runCatching { context.applicationContext.unregisterReceiver(receiver) }
        permissionRequestedAt.clear()
        aoaAttemptedAt.clear()
    }

    private fun requestUsbPermission(context: Context, usbManager: UsbManager, device: UsbDevice) {
        val now = SystemClock.elapsedRealtime()
        val last = permissionRequestedAt[device.deviceName] ?: 0L
        if (now - last < PERMISSION_THROTTLE_MS) return
        permissionRequestedAt[device.deviceName] = now
        val appCtx = context.applicationContext
        // Explicit package intent is required for FLAG_MUTABLE on Android 14+ (SDK 34+).
        val intent = Intent(ACTION_USB_PERMISSION).setPackage(appCtx.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(appCtx, device.deviceId, intent, flags)
        Log.i(TAG, "Requesting USB permission for ${device.deviceName} (vid=0x${device.vendorId.toString(16)} pid=0x${device.productId.toString(16)})")
        runCatching { usbManager.requestPermission(device, pi) }
            .onFailure { Log.w(TAG, "requestPermission failed for ${device.deviceName}: ${it.message}") }
    }

    data class OtgLink(
        val connection: UsbDeviceConnection,
        val usbInterface: UsbInterface,
        val input: InputStream,
        val output: OutputStream,
        val deviceName: String,
    ) : Closeable {
        override fun close() {
            runCatching { connection.releaseInterface(usbInterface) }
            runCatching { connection.close() }
        }
    }

    /**
     * Scans connected USB OTG devices. If a device is already in AOA accessory mode,
     * requests permission if needed and opens its bulk IN/OUT endpoints; otherwise
     * requests permission for candidate Android devices and runs the AOA handshake
     * so the display phone re-enumerates in accessory mode.
     */
    fun openOrNegotiate(context: Context): OtgLink? {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val devices = usbManager.deviceList.values
        val now = SystemClock.elapsedRealtime()

        // First prefer any device already in AOA accessory mode
        for (device in devices) {
            if (!isAccessoryModeDevice(device.vendorId, device.productId)) continue
            if (!usbManager.hasPermission(device)) {
                requestUsbPermission(context, usbManager, device)
                return null
            }
            openBulkLink(usbManager, device)?.let { return it }
        }

        // Otherwise request permission or initiate AOA handshake on candidate Android devices
        for (device in devices) {
            if (isLikelyHostPeripheral(device)) continue
            if (!usbManager.hasPermission(device)) {
                requestUsbPermission(context, usbManager, device)
                continue
            }
            val lastAttempt = aoaAttemptedAt[device.deviceName] ?: 0L
            if (now - lastAttempt < 8_000L) continue
            aoaAttemptedAt[device.deviceName] = now
            if (switchDeviceToAoa(usbManager, device)) {
                Log.i(TAG, "Switched USB OTG device ${device.deviceName} into AOA accessory mode")
                permissionRequestedAt.remove(device.deviceName)
            }
        }
        return null
    }

    fun switchDeviceToAoa(usbManager: UsbManager, device: UsbDevice): Boolean {
        val conn = usbManager.openDevice(device) ?: return false
        return try {
            val protoBuf = ByteArray(2)
            val protoLen = conn.controlTransfer(
                UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_VENDOR,
                AOA_GET_PROTOCOL,
                0,
                0,
                protoBuf,
                protoBuf.size,
                1500,
            )
            if (protoLen < 2) return false
            val version = (protoBuf[0].toInt() and 0xFF) or ((protoBuf[1].toInt() and 0xFF) shl 8)
            if (version < 1) return false

            sendString(conn, 0, MANUFACTURER)
            sendString(conn, 1, MODEL)
            sendString(conn, 2, DESCRIPTION)
            sendString(conn, 3, VERSION)
            sendString(conn, 4, URI)
            sendString(conn, 5, SERIAL)

            val started = conn.controlTransfer(
                UsbConstants.USB_DIR_OUT or UsbConstants.USB_TYPE_VENDOR,
                AOA_START,
                0,
                0,
                null,
                0,
                1500,
            )
            started >= 0
        } catch (e: Throwable) {
            Log.w(TAG, "AOA handshake failed on ${device.deviceName}: ${e.message}")
            false
        } finally {
            conn.close()
        }
    }

    private fun sendString(conn: UsbDeviceConnection, index: Int, value: String) {
        val bytes = (value + "\u0000").toByteArray(StandardCharsets.UTF_8)
        conn.controlTransfer(
            UsbConstants.USB_DIR_OUT or UsbConstants.USB_TYPE_VENDOR,
            AOA_SEND_STRING,
            0,
            index,
            bytes,
            bytes.size,
            1000,
        )
    }

    private fun openBulkLink(usbManager: UsbManager, device: UsbDevice): OtgLink? {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            var epIn: UsbEndpoint? = null
            var epOut: UsbEndpoint? = null
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) epIn = ep
                    else if (ep.direction == UsbConstants.USB_DIR_OUT) epOut = ep
                }
            }
            if (epIn != null && epOut != null) {
                val conn = usbManager.openDevice(device) ?: return null
                if (!conn.claimInterface(intf, true)) {
                    conn.close()
                    return null
                }
                return OtgLink(
                    connection = conn,
                    usbInterface = intf,
                    input = UsbBulkInputStream(conn, epIn),
                    output = UsbBulkOutputStream(conn, epOut),
                    deviceName = device.deviceName,
                )
            }
        }
        return null
    }

    private class UsbBulkInputStream(
        private val conn: UsbDeviceConnection,
        private val ep: UsbEndpoint,
    ) : InputStream() {
        private val one = ByteArray(1)
        override fun read(): Int = if (read(one, 0, 1) == 1) one[0].toInt() and 0xFF else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val chunk = len.coerceAtMost(65_536)
            val n = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                conn.bulkTransfer(ep, b, off, chunk, 5_000)
            } else {
                val tmp = if (off == 0) b else ByteArray(chunk)
                val r = conn.bulkTransfer(ep, tmp, chunk, 5_000)
                if (off != 0 && r > 0) System.arraycopy(tmp, 0, b, off, r)
                r
            }
            if (n < 0) throw IOException("USB OTG bulk read error ($n)")
            return n
        }
    }

    private class UsbBulkOutputStream(
        private val conn: UsbDeviceConnection,
        private val ep: UsbEndpoint,
    ) : OutputStream() {
        private val one = ByteArray(1)
        override fun write(b: Int) {
            one[0] = b.toByte()
            write(one, 0, 1)
        }
        override fun write(b: ByteArray, off: Int, len: Int) {
            var pos = off
            var remaining = len
            while (remaining > 0) {
                val chunk = remaining.coerceAtMost(65_536)
                val n = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    conn.bulkTransfer(ep, b, pos, chunk, 5_000)
                } else {
                    val slice = if (pos == 0 && chunk == b.size) b else b.copyOfRange(pos, pos + chunk)
                    conn.bulkTransfer(ep, slice, chunk, 5_000)
                }
                if (n < 0) throw IOException("USB OTG bulk write error ($n)")
                pos += n
                remaining -= n
            }
        }
    }
}
