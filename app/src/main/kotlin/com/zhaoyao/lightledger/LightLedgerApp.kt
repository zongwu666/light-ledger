package com.zhaoyao.lightledger

import android.app.Application
import com.zhaoyao.lightledger.data.LedgerRepository
import com.zhaoyao.lightledger.i18n.Lang
import com.zhaoyao.lightledger.util.BillInboxWatcher
import com.zhaoyao.lightledger.util.CryptoBox

class LightLedgerApp : Application() {
    lateinit var repository: LedgerRepository
        private set

    override fun onCreate() {
        super.onCreate()
        Lang.init(this)
        CryptoBox.init(this)
        repository = LedgerRepository(this)
        // v1.22：进程启动即开启账单收件箱监听（下载目录 FileObserver + MediaStore + 4 秒轮询），不再局限于下载流程 15 分钟
        runCatching { BillInboxWatcher.start(this) }
    }
}