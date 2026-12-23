package com.foolfox.reader.ui.reader

import androidx.compose.ui.graphics.Color

/** 色块纹理：用于仿 Anyview 主题色块上的格纹 / 布纹 / 木纹。 */
enum class ThemePattern { NONE, GRID, FABRIC, WOOD }

/**
 * 阅读配色方案：主题就是「阅读时的背景色 + 文字色」的搭配。
 * 前 9 套照 Anyview 主题面板采集，后 3 套为新增护眼方案。
 */
data class ReadingTheme(
    val name: String,
    val background: Color,
    val foreground: Color,
    val pattern: ThemePattern = ThemePattern.NONE,
)

/** 内置 12 种阅读配色：9 套 Anyview 系统配色 + 3 套新增护眼配色。 */
val READING_THEMES: List<ReadingTheme> = listOf(
    // —— Anyview 系统配色（9 套）——
    ReadingTheme("米黄", Color(0xFFE3CBA3), Color(0xFF262626)),
    ReadingTheme("纹理米", Color(0xFFE8D7C0), Color(0xFF262626), pattern = ThemePattern.FABRIC),
    ReadingTheme("格纹青", Color(0xFFD5ECE9), Color(0xFF111111), pattern = ThemePattern.GRID),
    ReadingTheme("淡黄", Color(0xFFFFF5D0), Color(0xFF262626)),
    ReadingTheme("绿色", Color(0xFF7C9B78), Color(0xFFF5F7F0)),
    ReadingTheme("棕色", Color(0xFF8B734C), Color(0xFFFFF8EC)),
    ReadingTheme("黑色", Color(0xFF000000), Color(0xFFBDBDBD)),
    ReadingTheme("木纹", Color(0xFFD9AA72), Color(0xFF3B2A1A), pattern = ThemePattern.WOOD),
    ReadingTheme("淡青纹理", Color(0xFFCDE6E3), Color(0xFF1A2B2B)),

    // —— 新增 3 套护眼配色 ——
    ReadingTheme("护眼·暖杏", Color(0xFFF3E3C8), Color(0xFF3A2D1F)),
    ReadingTheme("护眼·浅豆沙", Color(0xFFF1DAD5), Color(0xFF3B2A28)),
    ReadingTheme("护眼·雾蓝灰", Color(0xFFDDE6EC), Color(0xFF25313A)),
)

/** 默认主题：格纹青（Anyview 主题面板当前选中项）。 */
val DEFAULT_THEME: ReadingTheme get() = READING_THEMES[2]
