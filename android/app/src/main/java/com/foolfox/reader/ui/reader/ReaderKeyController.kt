package com.foolfox.reader.ui.reader

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent

/**
 * 音量键翻页桥接：Android 物理按键只能由 Activity 的 onKeyDown/onKeyUp 收到，
 * Compose 阅读页无法直接监听，所以用这个单例把事件转给当前阅读页。
 *
 * 行为约定（仿 Anyview 的 useVolumeKey，方向按用户确认的映射）：
 * - VOLUME_UP   → 上一页
 * - VOLUME_DOWN → 下一页
 * - 只在「阅读页在前台 + 开关开启 + 没有菜单/面板/搜索遮挡」时拦截；
 *   其余情况交给系统，正常调节音量。
 * - 单击：立即翻一页；长按：渐进加速（自管理定时器，不依赖系统 repeat 节奏）：
 *   按住 300ms 内不重复（防误触），之后 200ms → 120ms → 70ms 一页。
 * - onKeyUp 必须返回 true 消费掉，否则系统音量仍会跟着变化。
 */
object ReaderKeyController {
    private val handler = Handler(Looper.getMainLooper())

    // 长按渐进加速节奏
    private const val GUARD_MS = 300L          // 按住 300ms 内不重复，防误触
    private const val STAGE1_MS = 200L         // 300~800ms
    private const val STAGE1_END = 800L
    private const val STAGE2_MS = 120L         // 800~1500ms
    private const val STAGE2_END = 1500L
    private const val STAGE3_MS = 70L          // >1500ms

    /** 当前是否处于阅读页（进入 true，退出 false）。 */
    var active: Boolean = false

    /** 当前是否允许音量键翻页（开关开且无面板遮挡）。 */
    var enabled: Boolean = false

    /** VOLUME_UP → 上一页。 */
    var onPrev: (() -> Unit)? = null

    /** VOLUME_DOWN → 下一页。 */
    var onNext: (() -> Unit)? = null

    /** 长按连翻用的无动画直切回调（250ms 翻页动画跟不上加速节奏）。 */
    var onFastPrev: (() -> Unit)? = null
    var onFastNext: (() -> Unit)? = null

    private var lastTurnAtMs = 0L
    private var heldKeyCode = 0            // 当前按住的音量键，0=未按住
    private var repeatRunnable: Runnable? = null

    fun onKeyDown(keyCode: Int): Boolean {
        if (!active || !enabled) return false
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false

        val now = SystemClock.elapsedRealtime()
        // 系统长按会产生 repeat 的 onKeyDown：已在按住的键直接消费，不重复触发首次翻页
        if (heldKeyCode == keyCode) return true

        heldKeyCode = keyCode
        lastTurnAtMs = now
        // 首次按下：立即翻一页（带动画）
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) onPrev?.invoke() else onNext?.invoke()

        // 启动自管理定时器：首次重复在 GUARD_MS 之后，之后按渐进节奏加速
        val repeat = object : Runnable {
            override fun run() {
                if (!active || !enabled || heldKeyCode != keyCode) return
                val held = SystemClock.elapsedRealtime() - lastTurnAtMs
                val fast = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) onFastPrev else onFastNext
                fast?.invoke()
                val delay = when {
                    held < STAGE1_END -> STAGE1_MS
                    held < STAGE2_END -> STAGE2_MS
                    else -> STAGE3_MS
                }
                handler.postDelayed(this, delay)
            }
        }
        repeatRunnable = repeat
        handler.postDelayed(repeat, GUARD_MS)
        return true
    }

    fun onKeyUp(keyCode: Int): Boolean {
        if (!active || !enabled) return false
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        stopRepeat()
        return true
    }

    /** 面板弹出/切后台/退出阅读页时调用：停止长按连翻。 */
    fun reset() {
        stopRepeat()
    }

    private fun stopRepeat() {
        heldKeyCode = 0
        repeatRunnable?.let { handler.removeCallbacks(it) }
        repeatRunnable = null
    }
}
