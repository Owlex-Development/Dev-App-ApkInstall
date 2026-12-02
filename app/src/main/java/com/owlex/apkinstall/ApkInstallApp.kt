package com.owlex.apkinstall

import android.app.Application

class ApkInstallApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
    }
}
