package com.foolfox.reader.ui.reader

import android.content.Context
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 阅读统计：本次 / 今日 / 累计阅读时长（秒）。
 * - 双状态驱动：仅当「在阅读页」且「前台」同时满足时计时；切书不中断，切后台暂停，返回书架结算。
 * - 暂停即落盘：切后台/返回书架时把未写入的增量写进 SP，进程被回收也不丢已读时长。
 * - 跨天归属：整段会话按「开始那天」计入今日，跨零点不污染次日、不清零当日已有记录。
 * - 计时用单调时钟 elapsedRealtime，不受系统时间被改影响；日期判断仍用 wall clock。
 */
object ReaderStats {
    private const val PREFS = "reader_stats"
    private const val KEY_TODAY_DATE = "today_date"
    private const val KEY_TODAY_SECONDS = "today_seconds"
    private const val KEY_TOTAL_SECONDS = "total_seconds"

    private var prefs: android.content.SharedPreferences? = null
    private fun sp(context: Context): android.content.SharedPreferences {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
        return prefs!!
    }

    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    // —— 双状态：只有两者都 true 才计时 ——
    private var inReader = false
    private var foreground = false
    private var running = false

    // —— 本次会话计时 ——
    private var sessionStartElapsed = 0L   // 当前计时段起点（单调时钟）
    private var accumulatedSeconds = 0L    // 本次会话已累计秒数（不含当前运行段）
    private var persistedSeconds = 0L      // 本次会话已写入 SP 的秒数
    private var sessionStartDay = ""       // 会话开始日，用于跨天归属

    /** 由 AppNavigation 调用：进入/离开阅读页。切书时 inReader 保持 true，故不中断。 */
    fun setReader(active: Boolean, context: Context) {
        if (inReader == active) return
        inReader = active
        reconcile(context)
        if (!inReader) resetSession()
    }

    /** 由 Activity 生命周期调用：前台/后台（切后台、锁屏、回前台）。 */
    fun setForeground(active: Boolean, context: Context) {
        if (foreground == active) return
        foreground = active
        reconcile(context)
    }

    /** 双状态变化时开始或暂停计时。 */
    private fun reconcile(context: Context) {
        val shouldRun = inReader && foreground
        if (shouldRun && !running) {
            // 一段全新会话开始时记录归属日；切后台再回来不算新会话，不更新
            if (accumulatedSeconds == 0L && persistedSeconds == 0L) {
                sessionStartDay = todayKey()
            }
            sessionStartElapsed = SystemClock.elapsedRealtime()
            running = true
        } else if (!shouldRun && running) {
            accumulatedSeconds += (SystemClock.elapsedRealtime() - sessionStartElapsed) / 1000L
            running = false
            flushToSp(context)
        }
    }

    /** 把未落盘的增量写入 SP，按会话开始日归属今日。 */
    private fun flushToSp(context: Context) {
        val delta = accumulatedSeconds - persistedSeconds
        if (delta <= 0L) return
        val p = sp(context)
        val savedDate = p.getString(KEY_TODAY_DATE, "")
        val today = if (savedDate == sessionStartDay) p.getLong(KEY_TODAY_SECONDS, 0L) else 0L
        val total = p.getLong(KEY_TOTAL_SECONDS, 0L)
        p.edit()
            .putString(KEY_TODAY_DATE, sessionStartDay)
            .putLong(KEY_TODAY_SECONDS, today + delta)
            .putLong(KEY_TOTAL_SECONDS, total + delta)
            .apply()
        persistedSeconds = accumulatedSeconds
    }

    /** 返回书架后清空会话，下次进书是新的「本次」。 */
    private fun resetSession() {
        accumulatedSeconds = 0L
        persistedSeconds = 0L
        sessionStartDay = ""
        running = false
    }

    /** 本次会话秒数（实时，含未结算部分）。 */
    fun sessionSeconds(): Long {
        val live = if (running) (SystemClock.elapsedRealtime() - sessionStartElapsed) / 1000L else 0L
        return (accumulatedSeconds + live).coerceAtLeast(0L)
    }

    /** 尚未写入 SP 的部分，供今日/累计展示时避免与已落盘部分重复计算。 */
    private fun unpersisted(): Long = (sessionSeconds() - persistedSeconds).coerceAtLeast(0L)

    /** 今日累计秒数（含当前会话未落盘部分）。 */
    fun todaySeconds(context: Context): Long {
        val p = sp(context)
        val savedDate = p.getString(KEY_TODAY_DATE, "")
        val today = if (savedDate == todayKey()) p.getLong(KEY_TODAY_SECONDS, 0L) else 0L
        return today + unpersisted()
    }

    /** 累计秒数（含当前会话未落盘部分）。 */
    fun totalSeconds(context: Context): Long =
        sp(context).getLong(KEY_TOTAL_SECONDS, 0L) + unpersisted()

    /** 秒数格式化为「N小时M分」或「N分」。 */
    fun format(seconds: Long): String {
        val minutes = seconds / 60L
        return when {
            minutes >= 60L -> "${minutes / 60L}小时${minutes % 60L}分"
            else -> "${minutes}分"
        }
    }
}
