package com.zhaoyao.lightledger

import android.app.Application
import com.zhaoyao.lightledger.data.LedgerRepository

class LightLedgerApp : Application() {
    lateinit var repository: LedgerRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = LedgerRepository(this)
    }
}