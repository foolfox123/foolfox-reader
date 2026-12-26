package com.foolfox.reader

import android.content.ComponentCallbacks2
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import com.foolfox.reader.ui.AppNavigation
import com.foolfox.reader.ui.reader.ReaderCacheManager
import com.foolfox.reader.ui.reader.ReaderKeyController
import com.foolfox.reader.ui.theme.ReaderTheme

/** 宿主 Activity：继承 FragmentActivity 以支持 androidx.biometric.BiometricPrompt。 */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ReaderTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppNavigation()
                }
            }
        }
    }

    /** 音量键翻页：仅在阅读页且开关开启、无面板遮挡时交给 ReaderKeyController 处理。 */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (ReaderKeyController.onKeyDown(keyCode)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (ReaderKeyController.onKeyUp(keyCode)) return true
        return super.onKeyUp(keyCode, event)
    }

    /**
     * 内存紧张时主动回收可变现缓存：字体缓存 + 阅读页非当前章 LRU。
     * 只清「可重建」的缓存，不碰解析缓存（磁盘 SP）与当前章排版页。
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // TRIM_MEMORY_UI_HIDDEN(20) 只表示界面不可见（普通切后台），并非内存不足；
        // 若据此清掉相邻章预排缓存，回前台首次跨章会退化成超时直切、丢失翻页动画。
        // 只在真正内存紧张时回收：RUNNING_CRITICAL(15)、BACKGROUND(40)/MODERATE/COMPLETE。
        if (level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN &&
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            ReaderCacheManager.trimMemory()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        ReaderCacheManager.trimMemory()
    }
}
