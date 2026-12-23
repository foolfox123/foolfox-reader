package com.foolfox.reader.ui.reader

import com.foolfox.reader.data.FontRepository
import java.lang.ref.WeakReference

/**
 * 进程级内存回收入口：弱引用持有当前活跃的阅读页 ViewModel，
 * 在系统内存紧张时（Activity.onTrimMemory / onLowMemory）清理可回收缓存。
 *
 * 只持有弱引用，ViewModel 退出阅读页后正常回收；磁盘解析缓存不清（清了反而变慢），
 * 但会释放 C++ 层内存解析器缓存。
 */
object ReaderCacheManager {
    private var activeVm = WeakReference<ReaderViewModel>(null)

    fun register(vm: ReaderViewModel) {
        activeVm = WeakReference(vm)
    }

    fun unregister(vm: ReaderViewModel) {
        if (activeVm.get() === vm) activeVm = WeakReference(null)
    }

    /** 由 MainActivity 在内存紧张时调用：清字体缓存 + 当前阅读页的非当前章 LRU。 */
    fun trimMemory() {
        FontRepository.trimMemory()
        activeVm.get()?.trimMemory()
    }
}
