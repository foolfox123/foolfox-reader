package com.foolfox.reader.ui.reader

import android.content.Context
import com.foolfox.reader.data.FontRepository
import java.io.File

/**
 * 阅读设置持久化（SharedPreferences）：字号 / 行距 / 左右边距 / 主题 / 字体 / 音量键翻页 / 字体加粗 / 加密书架口令。
 * 字号/行距/边距/主题/字体在用户「确认」时写入，面板内拖动只预览不落盘；
 * 音量键翻页与字体加粗两个开关点按即生效并即时落盘，不参与确认/取消。
 * 加密书架口令默认 "456"，仅通过验证后可修改，无恢复默认入口。
 */
object ReaderPrefs {
    private const val NAME = "reader_settings"
    private const val KEY_FONT_SIZE = "font_size"
    private const val KEY_LINE_SPACING = "line_spacing"
    private const val KEY_MARGIN = "left_margin"
    private const val KEY_THEME = "theme_name"
    private const val KEY_FONT_NAME = "font_name"
    private const val KEY_FONT_FILE = "font_file"
    private const val KEY_VOLUME_KEY = "use_volume_key"
    private const val KEY_FONT_BOLD = "font_bold"
    private const val KEY_SHELF_PASSWORD = "shelf_password"

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun fontSize(context: Context): Float = sp(context).getFloat(KEY_FONT_SIZE, 20f)

    /** 行距百分比（净空占字号比例）：0~100，默认 25。旧版本可能存过负值，读取时夹到 0。 */
    fun lineSpacing(context: Context): Float =
        sp(context).getFloat(KEY_LINE_SPACING, 25f).coerceIn(0f, 100f)

    /** 左右边距（dp）：0~100，每 5 一档，默认 25。 */
    fun margin(context: Context): Float = sp(context).getFloat(KEY_MARGIN, 25f)

    fun theme(context: Context): ReadingTheme {
        val saved = sp(context).getString(KEY_THEME, null)
        return READING_THEMES.find { it.name == saved } ?: DEFAULT_THEME
    }

    fun fontItem(context: Context): FontRepository.FontItem {
        val p = sp(context)
        val name = p.getString(KEY_FONT_NAME, null) ?: return FontRepository.FontItem("系统默认", null)
        val path = p.getString(KEY_FONT_FILE, null) ?: return FontRepository.FontItem("系统默认", null)
        val file = File(path)
        // 字体文件被删掉时回退系统默认，避免排版测量失败
        if (!file.exists()) return FontRepository.FontItem("系统默认", null)
        return FontRepository.FontItem(name, file)
    }

    /** 音量键翻页：默认开（与 Anyview 一致）。 */
    fun volumeKey(context: Context): Boolean = sp(context).getBoolean(KEY_VOLUME_KEY, true)

    /** 字体加粗（Skia 合成粗体）：默认关。 */
    fun fontBold(context: Context): Boolean = sp(context).getBoolean(KEY_FONT_BOLD, false)

    /** 加密书架降级数字口令：默认 "456"。 */
    fun shelfPassword(context: Context): String =
        sp(context).getString(KEY_SHELF_PASSWORD, "456") ?: "456"

    fun saveShelfPassword(context: Context, password: String) {
        sp(context).edit().putString(KEY_SHELF_PASSWORD, password).apply()
    }

    fun saveLayout(context: Context, fontSize: Float, lineSpacing: Float, margin: Float) {
        sp(context).edit()
            .putFloat(KEY_FONT_SIZE, fontSize)
            .putFloat(KEY_LINE_SPACING, lineSpacing)
            .putFloat(KEY_MARGIN, margin)
            .apply()
    }

    fun saveFont(context: Context, item: FontRepository.FontItem) {
        sp(context).edit()
            .putString(KEY_FONT_NAME, item.displayName)
            .putString(KEY_FONT_FILE, item.file?.absolutePath)
            .apply()
    }

    fun saveTheme(context: Context, theme: ReadingTheme) {
        sp(context).edit().putString(KEY_THEME, theme.name).apply()
    }

    fun saveVolumeKey(context: Context, enabled: Boolean) {
        sp(context).edit().putBoolean(KEY_VOLUME_KEY, enabled).apply()
    }

    fun saveFontBold(context: Context, enabled: Boolean) {
        sp(context).edit().putBoolean(KEY_FONT_BOLD, enabled).apply()
    }
}
