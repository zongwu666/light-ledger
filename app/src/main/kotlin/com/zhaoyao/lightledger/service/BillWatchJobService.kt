package com.zhaoyao.lightledger.service

import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import com.zhaoyao.lightledger.util.BillInboxWatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * v1.22：每 15 分钟一次的后台兜底扫描。
 *
 * 轻记在前台或有进程时由 BillInboxWatcher 的 FileObserver / MediaStore / 4 秒轮询即时识别；
 * 如果系统把轻记进程回收了，这个 JobScheduler 周期任务会在下次系统允许执行时重新拉起进程扫描「下载 / 文档」
 * 和已授权账单文件夹，不需要用户先打开轻记。仍然只读取文件名匹配的 csv / xlsx / zip（≤15MB），
 * 只写轻记自己的本地账本；没有任何网络请求。
 */
class BillWatchJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val p = params ?: return false
        val app = applicationContext
        // 开机后用户还没解锁（Direct Boot / 锁屏前）：数据库和下载目录不可读，直接结束等下一次周期
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val um = app.getSystemService(Context.USER_SERVICE) as? UserManager
            if (um != null && !um.isUserUnlocked) {
                jobFinished(p, false)
                return false
            }
        }
        work?.cancel()
        work = scope.launch {
            try {
                BillInboxWatcher.start(app)
                // v1.25：后台兜底扫描跑在可能被随时回收的短进程里，必须自己完成「稳定性二次确认」：
                // scanInternal 第一次看到新文件只记录到内存 pending，900ms 后的第二次扫描才会真正导入。
                // 旧版只扫一次就结束，进程被回收后 pending 丢失，后台任务永远导不进来。
                BillInboxWatcher.scanNow(app, includeKnown = false, notify = true)
                delay(1_600L)
                BillInboxWatcher.scanNow(app, includeKnown = false, notify = true)
            } catch (_: Throwable) {
                // 权限被回收 / 文件被占用等情况：本次跳过，15 分钟后的下一次继续
            } finally {
                Handler(Looper.getMainLooper()).post {
                    runCatching { jobFinished(p, false) }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        work?.cancel()
        work = null
        // 返回 false：系统无需重试本次，按 15 分钟周期继续即可
        return false
    }
}