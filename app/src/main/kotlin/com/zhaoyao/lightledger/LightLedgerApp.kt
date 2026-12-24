package com.zhaoyao.lightledger

import android.app.Application
import com.zhaoyao.lightledger.data.LedgerRepository
import com.zhaoyao.lightledger.i18n.Lang
import com.zhaoyao.lightledger.util.CryptoBox

class LightLedgerApp : Application() {
    lateinit var repository: LedgerRepository
        private set

    override fun onCreate() {
        super.onCreate()
        Lang.init(this)
        CryptoBox.init(this)
        repository = LedgerRepository(this)
    }
}