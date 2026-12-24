package com.zhaoyao.lightledger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.zhaoyao.lightledger.LightLedgerApp
import com.zhaoyao.lightledger.util.Notifier
import kotlin.concurrent.thread

/** v1.18：自动记账通知上的「撤销」按钮 —— 只删掉刚自动写入的那一笔，不动账本其他记录或任何设置 */
class AutoRecordActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        if (intent.action != Notifier.ACTION_UNDO_AUTO_RECORD) return
        val id = intent.getLongExtra(EXTRA_RECORD_ID, -1L)
        if (id <= 0) return
        val app = context.applicationContext as? LightLedgerApp ?: return
        val pending = goAsync()
        thread(name = "auto-record-undo") {
            try {
                app.repository.deleteRecord(id)
                Notifier.cancelAutoRecorded(context, id)
            } catch (_: Throwable) {
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_RECORD_ID = "record_id"
    }
}