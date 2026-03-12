package com.example.tft

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.nio.ByteBuffer
import java.util.*

class MainActivity : ComponentActivity() {

    private val SERVICE_UUID = UUID.fromString("12345678-1234-1234-1234-1234567890ab")
    private val IMG_CHAR_UUID = UUID.fromString("abcd1234-1234-1234-1234-abcdef123456")
    private val BLK_CHAR_UUID = UUID.fromString("abcd1234-1234-1234-1234-abcdef999999")

    private var bluetoothGatt: BluetoothGatt? = null
    private var imgCharacteristic: BluetoothGattCharacteristic? = null
    private var blkCharacteristic: BluetoothGattCharacteristic? = null

    private var statusText by mutableStateOf("Đang khởi tạo...")
    private var isConnected by mutableStateOf(false)
    private var isDisplayOn by mutableStateOf(true)
    private var uploadProgress by mutableStateOf(0)
    private var isUploading by mutableStateOf(false)

    private val CHUNK_SIZE = 500
    private var mtuReady = false
    private var sendData: ByteArray? = null
    private var sendOffset = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!hasBlePermissions() || ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions()
        }
        setContent {
            MaterialTheme {
                Surface(color = MaterialTheme.colorScheme.background) { AppUI() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (hasBlePermissions() && !isConnected) scanAndConnect()
    }

    // --- LOGIC CẮT ẢNH VUÔNG VÀ SỬA LỖI HARDWARE BITMAP ---
    private fun processAndSend(originalBitmap: Bitmap) {
        // QUAN TRỌNG: Chuyển đổi Bitmap sang Config.ARGB_8888 để tránh lỗi HARDWARE
        val softwareBitmap = if (originalBitmap.config == Bitmap.Config.HARDWARE) {
            originalBitmap.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            originalBitmap
        }

        val width = softwareBitmap.width
        val height = softwareBitmap.height
        val newSize = if (width > height) height else width

        val left = (width - newSize) / 2
        val top = (height - newSize) / 2

        val croppedBitmap = Bitmap.createBitmap(softwareBitmap, left, top, newSize, newSize)
        val finalBitmap = Bitmap.createScaledBitmap(croppedBitmap, 240, 240, true)

        sendImage(finalBitmap)
    }

    // --- CAMERA & GALLERY LAUNCHERS ---

    private val takePictureLauncher = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        bitmap?.let { processAndSend(it) }
    }

    private val imagePickerLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            try {
                val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = ImageDecoder.createSource(contentResolver, it)
                    ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                        // ÉP BUỘC dùng bộ nhớ phần mềm để có thể đọc pixel
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Images.Media.getBitmap(contentResolver, it)
                }
                processAndSend(bitmap)
            } catch (e: Exception) {
                statusText = "Lỗi đọc ảnh: ${e.message}"
            }
        }
    }

    // ================= GIAO DIỆN (UI) =================

    @Composable
    fun AppUI() {
        val canInteract = isConnected && !isUploading

        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "TFT ESP32 PANEL",
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = 2.sp),
                color = MaterialTheme.colorScheme.primary
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = if (isConnected) ComposeColor(0xFFE8F5E9) else ComposeColor(0xFFFFEBEE)),
                modifier = Modifier.fillMaxWidth(),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(modifier = Modifier.size(10.dp), shape = MaterialTheme.shapes.small, color = if (isConnected) ComposeColor(0xFF4CAF50) else ComposeColor(0xFFF44336)) {}
                    Spacer(Modifier.width(12.dp))
                    Text(text = statusText, color = if (isConnected) ComposeColor(0xFF2E7D32) else ComposeColor(0xFFC62828), fontWeight = FontWeight.Medium)
                }
            }

            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    modifier = Modifier.fillMaxWidth().height(60.dp),
                    enabled = canInteract,
                    colors = ButtonDefaults.buttonColors(containerColor = if (isDisplayOn) ComposeColor(0xFF43A047) else ComposeColor(0xFF607D8B)),
                    onClick = { isDisplayOn = !isDisplayOn; sendBacklightCommand(isDisplayOn) }
                ) { Text(if (isDisplayOn) "MÀN HÌNH: ĐANG BẬT" else "MÀN HÌNH: ĐANG TẮT") }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        modifier = Modifier.weight(1f).height(60.dp),
                        enabled = canInteract,
                        onClick = { takePictureLauncher.launch() }
                    ) { Text("CHỤP ẢNH") }

                    Button(
                        modifier = Modifier.weight(1f).height(60.dp),
                        enabled = canInteract,
                        onClick = { imagePickerLauncher.launch("image/*") }
                    ) { Text("THƯ VIỆN") }
                }
            }

            AnimatedVisibility(visible = isUploading || uploadProgress > 0) {
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Đang truyền...", style = MaterialTheme.typography.bodyMedium)
                            Text("$uploadProgress%", fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        LinearProgressIndicator(progress = uploadProgress / 100f, modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            if (!isConnected && !isUploading) {
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { scanAndConnect() }) { Text("Tìm thiết bị ngay") }
            }
        }
    }

    // ================= LOGIC GỬI ẢNH (RGB565) =================

    @SuppressLint("MissingPermission")
    private fun sendNextChunk() {
        val data = sendData ?: return
        val char = imgCharacteristic ?: return
        val gatt = bluetoothGatt ?: return

        if (sendOffset >= data.size) {
            runOnUiThread {
                statusText = "Gửi thành công!"
                uploadProgress = 0
                isUploading = false
                gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
            }
            return
        }

        val length = minOf(CHUNK_SIZE, data.size - sendOffset)
        char.value = data.copyOfRange(sendOffset, sendOffset + length)
        char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT

        if (gatt.writeCharacteristic(char)) {
            sendOffset += length
            uploadProgress = (sendOffset.toFloat() / data.size.toFloat() * 100).toInt()
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendImage(bitmap: Bitmap) {
        if (!mtuReady || imgCharacteristic == null) {
            statusText = "Lỗi: Chưa sẵn sàng!"
            return
        }

        bluetoothGatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)

        isUploading = true
        uploadProgress = 1
        statusText = "Đang xử lý RGB565..."

        Thread {
            try {
                val buffer = ByteBuffer.allocate(240 * 240 * 2)
                for (y in 0 until 240) {
                    for (x in 0 until 240) {
                        val p = bitmap.getPixel(x, y)
                        val r = (Color.red(p) shr 3) and 0x1F
                        val g = (Color.green(p) shr 2) and 0x3F
                        val b = (Color.blue(p) shr 3) and 0x1F
                        val rgb565 = (r shl 11) or (g shl 5) or b
                        buffer.put((rgb565 shr 8).toByte())
                        buffer.put((rgb565 and 0xFF).toByte())
                    }
                }
                sendData = buffer.array()
                sendOffset = 0
                runOnUiThread {
                    statusText = "Đang gửi ảnh..."
                    sendNextChunk()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText = "Lỗi xử lý: ${e.message}"
                    isUploading = false
                }
            }
        }.start()
    }

    // ================= KẾT NỐI & QUYỀN =================

    @SuppressLint("MissingPermission")
    private fun scanAndConnect() {
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            statusText = "Hãy bật Bluetooth!"
            return
        }
        val scanner = adapter.bluetoothLeScanner ?: return
        statusText = "Đang tìm ESP32_Display..."

        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (result.device.name == "ESP32_Display") {
                    scanner.stopScan(this)
                    statusText = "Tìm thấy! Đang kết nối..."
                    result.device.connectGatt(this@MainActivity, false, gattCallback)
                }
            }
        })
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                bluetoothGatt = gatt
                isConnected = true
                runOnUiThread { statusText = "Đã kết nối!" }
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                isConnected = false
                isUploading = false
                bluetoothGatt = null
                mtuReady = false
                runOnUiThread { statusText = "Mất kết nối!" }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val service = gatt.getService(SERVICE_UUID)
            if (service != null) {
                imgCharacteristic = service.getCharacteristic(IMG_CHAR_UUID)
                blkCharacteristic = service.getCharacteristic(BLK_CHAR_UUID)
                gatt.requestMtu(517)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                mtuReady = true
                blkCharacteristic?.let { gatt.readCharacteristic(it) }
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, char: BluetoothGattCharacteristic, status: Int) {
            if (char.uuid == IMG_CHAR_UUID && status == BluetoothGatt.GATT_SUCCESS) {
                sendNextChunk()
            }
        }

        override fun onCharacteristicRead(gatt: BluetoothGatt, char: BluetoothGattCharacteristic, status: Int) {
            if (char.uuid == BLK_CHAR_UUID && status == BluetoothGatt.GATT_SUCCESS) {
                val value = char.value?.decodeToString() ?: "1"
                isDisplayOn = (value == "1")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendBacklightCommand(isOn: Boolean) {
        val char = blkCharacteristic ?: return
        val gatt = bluetoothGatt ?: return
        char.value = (if (isOn) "1" else "0").toByteArray()
        gatt.writeCharacteristic(char)
    }

    private fun hasBlePermissions() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    } else ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestPermissions() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.CAMERA)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.CAMERA)
        }
        ActivityCompat.requestPermissions(this, perms, 1)
    }
}