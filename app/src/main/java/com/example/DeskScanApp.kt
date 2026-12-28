package com.example

import android.app.Application
import androidx.room.Room
import com.example.data.AppDatabase
import com.example.data.ScanRepository
import com.example.usb.UsbScannerManager

class AppContainer(application: Application) {
    val database: AppDatabase by lazy {
        Room.databaseBuilder(
            application,
            AppDatabase::class.java,
            "deskscan_usb.db",
        ).build()
    }

    val scanRepository: ScanRepository by lazy {
        ScanRepository(application, database.scanDao())
    }

    val usbScannerManager: UsbScannerManager by lazy {
        UsbScannerManager(application)
    }
}

class DeskScanApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
