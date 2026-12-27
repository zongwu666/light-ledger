package com.zhaoyao.lightledger

import android.app.Application
import com.zhaoyao.lightledger.data.LedgerRepository
import com.zhaoyao.lightledger.i18n.Lang
import com.zhaoyao.lightledger.util.A11ySetup
import com.zhaoyao.lightledger.util.BillInboxWatcher
import com.zhaoyao.lightledger.util.CryptoBox
import com.zhaoyao.lightledger.util.UsbStayAwake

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
        // v1.35：如果启动时正插着 USB，立即按设置保持屏幕常亮；拔线由广播接收器释放
        runCatching { UsbStayAwake.refresh(this) }
        // v1.36：已通过 ADB 授予权限且之前开过无障碍时，更新/重启后自动把轻记无障碍服务恢复，避免补漏和付款识别失效
        runCatching { A11ySetup.autoRestoreIfAllowed(this) }
    }
}