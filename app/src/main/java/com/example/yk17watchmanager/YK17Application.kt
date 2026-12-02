package com.example.yk17watchmanager

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import com.polidea.rxandroidble3.LogConstants
import com.polidea.rxandroidble3.LogOptions
import com.polidea.rxandroidble3.RxBleClient
import com.topstep.fitcloud.sdk.v2.FcSDK
import com.topstep.fitcloud.sdk.v2.features.FcBuiltInFeatures
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import timber.log.Timber

class YK17Application : Application() {
    lateinit var fcSDK: FcSDK
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())

        RxBleClient.updateLogOptions(
            LogOptions.Builder()
                .setShouldLogAttributeValues(BuildConfig.DEBUG)
                .setShouldLogScannedPeripherals(false)
                .setMacAddressLogSetting(if (BuildConfig.DEBUG) LogConstants.MAC_ADDRESS_FULL else LogConstants.NONE)
                .setUuidsLogSetting(if (BuildConfig.DEBUG) LogConstants.UUIDS_FULL else LogConstants.NONE)
                .setLogLevel(if (BuildConfig.DEBUG) LogConstants.DEBUG else LogConstants.INFO)
                .build()
        )

        fcSDK = FcSDK.Builder(
            this,
            processLifecycleObserver = ProcessLifecycleOwner.get().lifecycle
        )
            .setTestStrictMode(BuildConfig.DEBUG)
            .setBuiltInFeatures(
                FcBuiltInFeatures(
                    autoSetLanguage = true
                )
            )
            .build()

        // Prevent known RxJava exceptions from crashing the app while BLE reconnects.
        RxJavaPlugins.setErrorHandler { error ->
            if (BuildConfig.DEBUG) Timber.e(error, "RxJava")
        }

        // Connector must be created from the main thread during SDK initialization.
        fcSDK.connector
    }
}
