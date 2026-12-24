package com.zhaoyao.lightledger.ui

import kotlinx.coroutines.flow.MutableStateFlow

data class IncomingBackup(val name: String, val text: String)

/** 从微信 / 文件管理「用轻记打开」收到的备份文件，交给「我的」页弹密码/确认框恢复 */
object BackupInbox {
    val incoming = MutableStateFlow<IncomingBackup?>(null)

    fun offer(name: String, text: String) {
        incoming.value = IncomingBackup(name, text)
    }

    fun consume() {
        incoming.value = null
    }
}