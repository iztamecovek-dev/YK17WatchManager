package com.example.yk17watchmanager

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.polidea.rxandroidble3.LogConstants
import com.polidea.rxandroidble3.LogOptions
import com.polidea.rxandroidble3.RxBleClient
import com.topstep.fitcloud.sdk.v2.FcSDK
import com.topstep.fitcloud.sdk.v2.features.FcBuiltInFeatures
import com.topstep.wearkit.base.ProcessLifecycleManager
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

        val processLifecycleManager = MyProcessLifecycleManager().also {
            registerActivityLifecycleCallbacks(it)
        }

        fcSDK = FcSDK.Builder(
            application = this,
            processLifecycleObserver = processLifecycleManager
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

private class MyProcessLifecycleManager :
    ProcessLifecycleManager(), Application.ActivityLifecycleCallbacks {

    private var startCount = 0

    override fun onActivityStarted(activity: Activity) {
        startCount++
        if (startCount == 1) setForeground(true)
    }

    override fun onActivityStopped(activity: Activity) {
        startCount--
        if (startCount == 0) setForeground(false)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
