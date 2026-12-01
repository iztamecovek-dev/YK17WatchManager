package com.example.yk17watchmanager

import android.Manifest
import android.bluetooth.BluetoothAdapter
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
import com.topstep.fitcloud.sdk.v2.model.device.FcDeviceInfo
import com.topstep.fitcloud.sdk.v2.model.device.FcDeviceInfo.Feature
import com.topstep.fitcloud.sdk.v2.model.device.FcDevice
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {
    private val app get() = application as YK17Application
    private val sdk get() = app.fcSDK
    private val disposables = CompositeDisposable()

    private lateinit var status: TextView
    private lateinit var deviceInfo: TextView
    private lateinit var fileText: TextView
    private lateinit var fileInfo: TextView
    private lateinit var log: TextView
    private lateinit var devicesView: ListView
    private lateinit var progress: ProgressBar
    private lateinit var pushButton: Button

    private val devices = mutableListOf<FcDevice>()
    private lateinit var deviceAdapter: ArrayAdapter<String>
    private var selectedDevice: FcDevice? = null
    private var selectedBin: Uri? = null
    private var selectedBinFile: File? = null
    private var dialInfo: Any? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { scanDevices() }

    private val pickBin = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        selectedBin = uri
        fileText.text = "BIN: ${uri.lastPathSegment ?: "mask.bin"}"
        fileInfo.text = "Pripremam fajl..."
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

        deviceAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        devicesView.adapter = deviceAdapter

        findViewById<Button>(R.id.scan).setOnClickListener { ensureBluetoothPermissions() }
        findViewById<Button>(R.id.pickBin).setOnClickListener {
            pickBin.launch(arrayOf("application/octet-stream", "application/bin", "*/*"))
        }
        pushButton.setOnClickListener { pushDial() }

        devicesView.setOnItemClickListener { _, _, position, _ ->
            selectedDevice = devices[position]
            connectSelectedDevice()
        }

        appendLog("YK17 Watch Manager v0.4")
        appendLog("Cilj: YK17 / firmware V1.01 8C09 / UI 7574-1")
        appendLog("Dial push: FitCloudPro SDK")
    }

    private fun ensureBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            val needed = arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (needed.isNotEmpty()) {
                permissionLauncher.launch(needed.toTypedArray())
                return
            }
        }
        scanDevices()
    }

    private fun scanDevices() {
        val bt = (getSystemService(BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter
        if (!bt.isEnabled) {
            status.text = "Uključi Bluetooth."
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }

        devices.clear()
        deviceAdapter.clear()
        status.text = "Tražim YK17 / FitCloud uređaje..."
        appendLog("SDK BLE scan started")

        disposables.add(
            sdk.scanner.scan(30, java.util.concurrent.TimeUnit.SECONDS, checkLocationServiceFirst = false, acceptEmptyDeviceName = true)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ device ->
                    if (devices.none { it.address == device.address }) {
                        devices.add(device)
                        deviceAdapter.add("${device.name ?: "YK17"}\n${device.address}")
                        deviceAdapter.notifyDataSetChanged()
                    }
                }, { error ->
                    status.text = "Skeniranje nije uspjelo: ${error.message ?: error.javaClass.simpleName}"
                    appendLog("Scan error: ${error.message}")
                }, {
                    status.text = "Skeniranje završeno. Izaberi sat."
                    appendLog("SDK scan finished. Pronađeno: ${devices.size}")
                })
        )
    }

    private fun connectSelectedDevice() {
        val d = selectedDevice ?: return
        status.text = "Povezujem ${d.name ?: "YK17"}..."
        deviceInfo.text = "MAC: ${d.address}\nNaziv: ${d.name ?: "YK17"}\nStatus: povezivanje..."
        appendLog("Connecting ${d.address}")

        // LOGIN mode is used by default so the app does not silently erase watch data.
        // If the watch has never been bound to this app/user, a separate first-bind flow is needed.
        sdk.connector.connect(
            address = d.address,
            userId = "yk17-watch-manager",
            bindOrLogin = false,
            sex = false,
            age = 30,
            height = 175f,
            weight = 75f
        )

        disposables.add(
            sdk.connector.observerConnectorState()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ state ->
                    appendLog("Connection state: $state")
                    status.text = "Status: $state"
                    if (state.name == "CONNECTED") loadDeviceInfo()
                }, { error ->
                    status.text = "Greška veze: ${error.message ?: error.javaClass.simpleName}"
                    appendLog("Connection error: ${error.message}")
                })
        )
    }

    private fun loadDeviceInfo() {
        val device = sdk.connector.getDevice()
        val info = device?.deviceInfo
        val name = device?.name ?: "YK17"
        val address = device?.address ?: selectedDevice?.address ?: "-"

        deviceInfo.text = buildString {
            append("MAC: $address\n")
            append("Naziv: $name\n")
            append("Status: povezan\n")
            if (info != null) append("Model: ${info.model ?: "-"}\n")
            if (info != null) append("Firmware: ${info.firmwareVersion ?: "-"}\n")
        }

        val supported = info?.isSupportFeature(Feature.DIAL_PUSH) == true
        appendLog("DIAL_PUSH supported: $supported")
        if (supported) {
            requestDialInfo()
        } else {
            status.text = "Sat je povezan, ali DIAL_PUSH nije prijavljen."
            pushButton.isEnabled = false
        }
    }

    private fun requestDialInfo() {
        status.text = "Čitam prostor za maske..."
        disposables.add(
            sdk.connector.settingsFeature().requestDialPushInfo()
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ info ->
                    dialInfo = info
                    val spaces = info.dialSpaces
                    appendLog("Dial shape: ${info.shape}")
                    appendLog("Dial spaces: ${spaces?.size ?: 0}")
                    spaces?.forEachIndexed { index, space ->
                        appendLog("Space[$index]: pushable=${space.isPushable}, size=${space.spaceSize}KB, flag=${space.binFlag}")
                    }
                    status.text = "YK17 spreman za masku."
                    pushButton.isEnabled = selectedBinFile != null
                }, { error ->
                    status.text = "Ne mogu pročitati dial informacije."
                    appendLog("Dial info error: ${error.message}")
                })
        )
    }

    private fun pushDial() {
        val file = selectedBinFile
        if (file == null) {
            Toast.makeText(this, "Prvo izaberi BIN masku.", Toast.LENGTH_SHORT).show()
            return
        }
        val info = dialInfo
        if (info == null) {
            Toast.makeText(this, "Prvo poveži YK17.", Toast.LENGTH_SHORT).show()
            return
        }

        // We intentionally use the SDK's DIAL DFU path instead of raw BLE writes.
        // The SDK handles the FitCloud protocol, packetization and reconnect behavior.
        val spaces = (info as com.topstep.fitcloud.sdk.v2.model.settings.FcDialPushInfo).dialSpaces
        val selectedSpace = spaces?.firstOrNull { it.isPushable }
        val flag = selectedSpace?.binFlag ?: 0
        val sizeKb = (file.length() / 1024L).coerceAtLeast(1L)

        if (selectedSpace != null && selectedSpace.spaceSize < sizeKb) {
            status.text = "BIN je prevelik za izabranu memoriju sata."
            appendLog("BIN ${sizeKb}KB > space ${selectedSpace.spaceSize}KB")
            return
        }

        progress.progress = 0
        pushButton.isEnabled = false
        status.text = "Šaljem masku..."
        appendLog("DIAL PUSH started, flag=$flag, size=${sizeKb}KB")

        val manager = sdk.connector.newDfuManager()
        disposables.add(
            manager.start(
                com.topstep.fitcloud.sdk.v2.utils.FcDfuManager.DfuType.DIAL,
                Uri.fromFile(file),
                flag
            )
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe({ p ->
                    progress.progress = p
                    status.text = "Instalacija maske: $p%"
                }, { error ->
                    pushButton.isEnabled = true
                    status.text = "Instalacija nije uspjela."
                    appendLog("DIAL PUSH error: ${error.message ?: error.javaClass.simpleName}")
                    Toast.makeText(this, "Greška pri instalaciji maske.", Toast.LENGTH_LONG).show()
                }, {
                    progress.progress = 100
                    pushButton.isEnabled = true
                    status.text = "Maska je uspješno instalirana."
                    appendLog("DIAL PUSH finished successfully")
                    Toast.makeText(this, "Maska je postavljena na YK17.", Toast.LENGTH_LONG).show()
                })
        )
    }

    private fun copyUriToCache(uri: Uri) {
        Thread {
            try {
                val file = File(cacheDir, "selected_watchface.bin")
                contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { "Nije moguće otvoriti BIN" }
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                }
                selectedBinFile = file
                runOnUiThread {
                    fileInfo.text = "Veličina: ${formatBytes(file.length())}"
                    status.text = "BIN je spreman."
                    appendLog("BIN copied to cache: ${file.length()} bytes")
                    pushButton.isEnabled = dialInfo != null
                }
            } catch (e: Exception) {
                runOnUiThread {
                    fileInfo.text = "Greška: ${e.message}"
                    status.text = "BIN nije moguće učitati."
                }
            }
        }.start()
    }

    private fun formatBytes(n: Long): String = when {
        n >= 1024 * 1024 -> "%.2f MB".format(n / 1024.0 / 1024.0)
        n >= 1024 -> "%.1f KB".format(n / 1024.0)
        else -> "$n B"
    }

    private fun appendLog(message: String) {
        runOnUiThread { log.text = (log.text.toString() + "\n" + message).trim() }
    }

    override fun onDestroy() {
        disposables.clear()
        sdk.connector.close()
        super.onDestroy()
    }
}
