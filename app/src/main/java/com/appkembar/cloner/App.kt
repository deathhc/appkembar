package com.appkembar.cloner

import android.app.Application
import com.appkembar.cloner.data.CloneRepo

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CloneRepo.init(this)
    }
}
