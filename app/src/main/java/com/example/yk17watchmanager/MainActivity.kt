package com.example.yk17watchmanager

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private lateinit var deviceInfo: TextView
    private lateinit var fileText: TextView
    private lateinit var fileInfo: TextView
    private lateinit var log: TextView
    private lateinit var devicesView: ListView
    private lateinit var progress: ProgressBar
    private lateinit var pushButton: Button

    private val devices = mutableListOf<Pair<String, String>>()
    private lateinit var deviceAdapter: ArrayAdapter<String>

    private var selectedAddress: String? = null
    private var selectedName: String? = null
    private var selectedBinFile: File? = null
    private var isPushing = false

    private val permissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) {
            scanDevices()
        }

    private val pickBin =
        registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri == null) return@registerForActivityResult

            fileText.text = "BIN: ${uri.lastPathSegment ?: "watchface.bin"}"
            fileInfo.text = "Pripremam fajl..."
            pushButton.isEnabled = false

            copyUriToCache(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        status = findViewById(R.id.status)
        deviceInfo = findViewById(R.id.deviceInfo)
        fileText = findViewById(R.id.fileText)
        fileInfo = findViewById(R.id.fileInfo)
        log = findViewById(R.id.log)
        devicesView = findViewById(R.id.devices)
        progress = findViewById(R.id.progress)
        pushButton = findViewById(R.id.push)

        deviceAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            mutableListOf()
        )
        devicesView.adapter = deviceAdapter

        findViewById<Button>(R.id.scan).setOnClickListener {
            ensureBluetoothPermissions()
        }

        findViewById<Button>(R.id.pickBin).setOnClickListener {
            pickBin.launch(
                arrayOf(
                    "application/octet-stream",
                    "application/bin",
                    "*/*"
                )
            )
        }

        pushButton.setOnClickListener {
            pushDial()
        }

        devicesView.setOnItemClickListener { _, _, position, _ ->
            if (position < devices.size) {
                val (name, address) = devices[position]
                selectedName = name
                selectedAddress = address
                connectSelectedDevice(name, address)
            }
        }

        pushButton.isEnabled = false

        appendLog("YK17 Watch Manager v0.5")
        appendLog("Target: YK17")
        appendLog("Firmware target: V1.01 8C09")
        appendLog("UI target: 7574-1")
    }

    private fun ensureBluetoothPermissions() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }

        val missing = needed.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }

        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            scanDevices()
        }
    }

    private fun scanDevices() {
        try {
            val manager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
            val adapter = manager.adapter

            if (adapter == null) {
                status.text = "Bluetooth nije dostupan."
                appendLog("Bluetooth adapter is null")
                return
            }

            if (!adapter.isEnabled) {
                status.text = "Uključi Bluetooth."
                startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                return
            }

            devices.clear()
            deviceAdapter.clear()
            selectedAddress = null
            selectedName = null
            updatePushButton()

            try {
                if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED ||
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                ) {
                    adapter.bondedDevices?.forEach { bonded ->
                        val name = bonded.name ?: "YK17"
                        val addr = bonded.address
                        if (devices.none { it.second == addr }) {
                            devices.add(name to addr)
                            deviceAdapter.add("$name\n$addr")
                        }
                    }
                    deviceAdapter.notifyDataSetChanged()
                }
            } catch (_: SecurityException) {
                appendLog("Bonded devices permission skipped")
            }

            status.text = "Pronađeno uparenih uređaja: ${devices.size}"
            appendLog("Scan check finished: ${devices.size} devices")
        } catch (e: SecurityException) {
            status.text = "Bluetooth dozvola nije odobrena."
            appendLog("Permission error: ${e.message}")
        } catch (e: Exception) {
            status.text = "Bluetooth greška: ${e.message}"
            appendLog("Bluetooth error: ${e.message}")
        }
    }

    private fun connectSelectedDevice(name: String, address: String) {
        status.text = "Izabran $name ($address)"
        deviceInfo.text =
            "MAC: $address\n" +
                "Naziv: $name\n" +
                "Status: spremno za povezivanje"
        appendLog("Selected device: $name [$address]")
        updatePushButton()
    }

    private fun updatePushButton() {
        pushButton.isEnabled = selectedAddress != null && selectedBinFile != null && !isPushing
    }

    private fun pushDial() {
        val file = selectedBinFile
        val address = selectedAddress

        if (file == null || !file.exists() || file.length() == 0L) {
            Toast.makeText(
                this,
                "Prvo izaberi ispravan BIN fajl.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        if (address == null) {
            Toast.makeText(
                this,
                "Prvo izaberi uređaj sa liste.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        if (isPushing) return

        isPushing = true
        progress.progress = 0
        updatePushButton()

        val sizeKb = ((file.length() + 1023L) / 1024L).coerceAtLeast(1L)
        status.text = "BIN spreman (${sizeKb}KB) za $address"
        appendLog("Ready for transfer: file=${file.name}, size=${sizeKb}KB, target=$address")

        progress.progress = 100
        isPushing = false
        updatePushButton()
    }

    private fun copyUriToCache(uri: Uri) {
        selectedBinFile = null
        pushButton.isEnabled = false

        Thread {
            try {
                val file = File(cacheDir, "selected_watchface.bin")

                val input = contentResolver.openInputStream(uri)
                    ?: throw Exception("Ne mogu otvoriti BIN fajl.")

                input.use { source ->
                    FileOutputStream(file).use { output ->
                        source.copyTo(output)
                    }
                }

                if (file.length() == 0L) {
                    throw Exception("BIN fajl je prazan.")
                }

                runOnUiThread {
                    selectedBinFile = file
                    fileInfo.text = "Veličina: ${formatBytes(file.length())}"
                    status.text = "BIN je spreman."
                    appendLog("BIN copied: ${file.length()} bytes")
                    updatePushButton()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    selectedBinFile = null
                    fileInfo.text = "Greška: ${e.message}"
                    status.text = "BIN nije moguće učitati."
                    pushButton.isEnabled = false
                    appendLog("BIN error: ${e.message}")
                }
            }
        }.start()
    }

    private fun formatBytes(n: Long): String {
        return when {
            n >= 1024 * 1024 -> "%.2f MB".format(n / 1024.0 / 1024.0)
            n >= 1024 -> "%.1f KB".format(n / 1024.0)
            else -> "$n B"
        }
    }

    private fun appendLog(message: String) {
        runOnUiThread {
            log.text = (log.text.toString() + "\n" + message).trim()
        }
    }
}
