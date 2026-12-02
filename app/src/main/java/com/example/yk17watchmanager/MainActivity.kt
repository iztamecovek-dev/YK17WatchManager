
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
import com.topstep.fitcloud.sdk.v2.model.device.FcDevice
import com.topstep.fitcloud.sdk.v2.model.device.FcDeviceInfo.Feature
import com.topstep.fitcloud.sdk.v2.model.settings.FcDialPushInfo
import com.topstep.fitcloud.sdk.v2.utils.FcDfuManager
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private val app get() = application as YK17Application
    private val sdk get() = app.fcSDK

    private val disposables = CompositeDisposable()
    private var connectionDisposable: Disposable? = null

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
    private var selectedBinFile: File? = null
    private var dialInfo: FcDialPushInfo? = null

    private var deviceInfoLoaded = false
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

            fileText.text =
                "BIN: ${uri.lastPathSegment ?: "watchface.bin"}"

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
                selectedDevice = devices[position]
                connectSelectedDevice()
            }
        }

        pushButton.isEnabled = false

        appendLog("YK17 Watch Manager v0.5")
        appendLog("Target: YK17")
        appendLog("Firmware target: V1.01 8C09")
        appendLog("UI target: 7574-1")
        appendLog("Transfer: FitCloud SDK DIAL DFU")
    }

    private fun ensureBluetoothPermissions() {

        val needed = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else if (Build.VERSION.SDK_INT >= 23) {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        } else {
            emptyArray()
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
            val manager =
                getSystemService(BLUETOOTH_SERVICE) as BluetoothManager

            val adapter = manager.adapter

            if (adapter == null) {
                status.text = "Bluetooth nije dostupan."
                return
            }

            if (!adapter.isEnabled) {
                status.text = "Uključi Bluetooth."

                startActivity(
                    Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                )
                return
            }

            devices.clear()
            deviceAdapter.clear()

            selectedDevice = null
            dialInfo = null
            deviceInfoLoaded = false

            pushButton.isEnabled = false

            status.text = "Tražim YK17 / FitCloud uređaje..."
            appendLog("BLE scan started")

            disposables.add(
                sdk.scanner.scan(
                    30,
                    TimeUnit.SECONDS,
                    checkLocationServiceFirst = false,
                    acceptEmptyDeviceName = true
                )
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(
                        { device ->

                            if (devices.none {
                                    it.address == device.address
                                }) {

                                devices.add(device)

                                deviceAdapter.add(
                                    "${device.name ?: "YK17"}\n${device.address}"
                                )

                                deviceAdapter.notifyDataSetChanged()

                                appendLog(
                                    "Found device: ${device.address}"
                                )
                            }
                        },
                        { error ->
                            status.text =
                                "Greška skeniranja: ${error.message}"

                            appendLog("Scan error: ${error.message}")
                        },
                        {
                            status.text =
                                "Skeniranje završeno: ${devices.size} uređaja"

                            appendLog("Scan finished")
                        }
                    )
            )

        } catch (e: SecurityException) {
            status.text = "Bluetooth dozvola nije odobrena."
            appendLog("Permission error: ${e.message}")

        } catch (e: Exception) {
            status.text = "Bluetooth greška: ${e.message}"
            appendLog("Bluetooth error: ${e.message}")
        }
    }

    private fun connectSelectedDevice() {

        val device = selectedDevice ?: return

        deviceInfoLoaded = false
        dialInfo = null
        pushButton.isEnabled = false

        status.text = "Povezujem ${device.name ?: "YK17"}..."

        deviceInfo.text =
            "MAC: ${device.address}\n" +
            "Naziv: ${device.name ?: "YK17"}\n" +
            "Status: povezivanje..."

        appendLog("Connecting: ${device.address}")

        connectionDisposable?.dispose()

        connectionDisposable =
            sdk.connector.observerConnectorState()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                    { state ->

                        appendLog("Connection state: $state")
                        status.text = "Status: $state"

                        if (
                            state.name == "CONNECTED" &&
                            !deviceInfoLoaded
                        ) {
                            deviceInfoLoaded = true
                            loadDeviceInfo()
                        }
                    },
                    { error ->
                        status.text =
                            "Greška veze: ${error.message}"

                        appendLog("Connection error: ${error.message}")
                    }
                )

        connectionDisposable?.let {
            disposables.add(it)
        }

        try {
            sdk.connector.connect(
                address = device.address,
                userId = "yk17-watch-manager",
                bindOrLogin = false,
                sex = false,
                age = 30,
                height = 175f,
                weight = 75f
            )
        } catch (e: Exception) {
            status.text = "Povezivanje nije uspjelo."
            appendLog("Connect error: ${e.message}")
        }
    }

    private fun loadDeviceInfo() {

        try {
            val device = sdk.connector.getDevice()
            val info = device?.deviceInfo

            val name = device?.name ?: "YK17"
            val address =
                device?.address ?: selectedDevice?.address ?: "-"

            deviceInfo.text = buildString {
                append("MAC: $address\n")
                append("Naziv: $name\n")
                append("Status: povezan\n")

                if (info != null) {
                    append("Model: ${info.model ?: "-"}\n")
                    append("Firmware: ${info.firmwareVersion ?: "-"}\n")
                }
            }

            val supported =
                info?.isSupportFeature(Feature.DIAL_PUSH) == true

            appendLog("DIAL_PUSH supported: $supported")

            if (supported) {
                requestDialInfo()
            } else {
                status.text =
                    "DIAL_PUSH nije prijavljen na ovom satu."

                pushButton.isEnabled = false
            }

        } catch (e: Exception) {
            status.text = "Greška čitanja sata."
            appendLog("Device info error: ${e.message}")
        }
    }

    private fun requestDialInfo() {

        status.text = "Čitam memoriju za maske..."

        disposables.add(
            sdk.connector.settingsFeature()
                .requestDialPushInfo()
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                    { info ->

                        dialInfo = info

                        val spaces = info.dialSpaces

                        appendLog("Dial shape: ${info.shape}")
                        appendLog("Dial spaces: ${spaces?.size ?: 0}")

                        spaces?.forEachIndexed { index, space ->
                            appendLog(
                                "Space[$index]: " +
                                    "pushable=${space.isPushable}, " +
                                    "size=${space.spaceSize}KB, " +
                                    "flag=${space.binFlag}"
                            )
                        }

                        val available =
                            spaces?.any { it.isPushable } == true

                        if (available) {
                            status.text = "YK17 spreman za masku."
                            updatePushButton()
                        } else {
                            status.text =
                                "Nema dostupnog prostora za masku."

                            pushButton.isEnabled = false
                        }
                    },
                    { error ->
                        status.text =
                            "Ne mogu pročitati dial informacije."

                        appendLog("Dial info error: ${error.message}")
                        pushButton.isEnabled = false
                    }
                )
        )
    }

    private fun updatePushButton() {
        val hasSpace =
            dialInfo?.dialSpaces?.any { it.isPushable } == true

        pushButton.isEnabled =
            hasSpace && selectedBinFile != null && !isPushing
    }

    private fun pushDial() {

        val file = selectedBinFile

        if (file == null || !file.exists() || file.length() == 0L) {
            Toast.makeText(
                this,
                "Prvo izaberi ispravan BIN fajl.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val info = dialInfo

        if (info == null) {
            Toast.makeText(
                this,
                "Prvo poveži YK17.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val selectedSpace =
            info.dialSpaces?.firstOrNull { it.isPushable }

        if (selectedSpace == null) {
            status.text = "Nema prostora za masku."
            return
        }

        val flag = selectedSpace.binFlag

        val sizeKb =
            ((file.length() + 1023L) / 1024L).coerceAtLeast(1L)

        if (selectedSpace.spaceSize < sizeKb) {
            status.text = "BIN je prevelik za memoriju sata."

            appendLog(
                "BIN: ${sizeKb}KB; available: ${selectedSpace.spaceSize}KB"
            )
            return
        }

        if (isPushing) return

        isPushing = true
        progress.progress = 0
        updatePushButton()

        status.text = "Šaljem masku preko FitCloud SDK-a..."

        appendLog(
            "DIAL PUSH started: flag=$flag size=${sizeKb}KB"
        )

        try {
            val manager = sdk.connector.newDfuManager()

            disposables.add(
                manager.start(
                    FcDfuManager.DfuType.DIAL,
                    Uri.fromFile(file),
                    flag
                )
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(
                        { percentage ->
                            progress.progress = percentage
                            status.text =
                                "Instalacija maske: $percentage%"
                        },
                        { error ->
                            isPushing = false
                            updatePushButton()

                            status.text = "Instalacija nije uspjela."

                            appendLog(
                                "DIAL PUSH error: ${error.message}"
                            )

                            Toast.makeText(
                                this,
                                "Greška pri instalaciji maske.",
                                Toast.LENGTH_LONG
                            ).show()
                        },
                        {
                            isPushing = false
                            progress.progress = 100
                            updatePushButton()

                            status.text =
                                "Maska je uspješno instalirana."

                            appendLog("DIAL PUSH finished")

                            Toast.makeText(
                                this,
                                "Maska je postavljena na YK17.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    )
            )

        } catch (e: Exception) {
            isPushing = false
            updatePushButton()

            status.text = "Greška pokretanja instalacije."
            appendLog("DFU error: ${e.message}")
        }
    }

    private fun copyUriToCache(uri: Uri) {

        selectedBinFile = null
        pushButton.isEnabled = false

        Thread {
            try {
                val file = File(
                    cacheDir,
                    "selected_watchface.bin"
                )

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

                    fileInfo.text =
                        "Veličina: ${formatBytes(file.length())}"

                    status.text = "BIN je spreman."

                    appendLog(
                        "BIN copied: ${file.length()} bytes"
                    )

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
            n >= 1024 * 1024 ->
                "%.2f MB".format(n / 1024.0 / 1024.0)

            n >= 1024 ->
                "%.1f KB".format(n / 1024.0)

            else -> "$n B"
        }
    }

    private fun appendLog(message: String) {
        runOnUiThread {
            log.text =
                (log.text.toString() + "\n" + message).trim()
        }
    }

    override fun onDestroy() {
        connectionDisposable?.dispose()
        disposables.clear()

        try {
            sdk.connector.close()
        } catch (_: Exception) {
        }

        super.onDestroy()
    }
}
