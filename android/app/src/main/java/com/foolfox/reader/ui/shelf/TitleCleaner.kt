package com.foolfox.reader.ui.shelf

/**
 * 书架书名清洗：只用于界面显示，不改动源文件名与数据库 title。
 *
 * 规则（按用户确认的「纯书名」）：
 * 1. 去掉成对方括号标记，如 [NTL绿别人] / 【更新】 / [已完结] / [1-60章]；
 * 2. 在「作者」字样处截断，只保留作者前的内容；
 * 3. 去掉书名号《》〈〉「」『』符号本身（保留里面的书名）；
 * 4. 去掉开头装饰符（★☆等）与残留孤立括号；
 * 5. 合并空白、去掉首尾标点。
 */
object TitleCleaner {
    // 成对方括号标记（半角 [] 与全角 【】）
    private val bracketMark = Regex("[\\[【][^\\]】\n]*[\\]】]")
    // 书名号（只去符号，保留内容）
    private val bookMark = Regex("[《》〈〉「」『』]")
    // 残留的孤立方括号
    private val strayBracket = Regex("[\\[\\]【】]")
    // 开头装饰符与空白
    private val leadingDecor = Regex("^[★☆✦✧◆◇■□▪▫●○\\s]+")
    // 连续空白
    private val spaces = Regex("\\s+")

    fun clean(title: String): String {
        var s = title
        // 1. 去成对方括号标记
        s = bracketMark.replace(s, "")
        // 2. 作者处截断
        val idx = s.indexOf("作者")
        if (idx > 0) s = s.substring(0, idx)
        // 3. 去书名号符号
        s = bookMark.replace(s, "")
        // 4. 去残留括号与开头装饰
        s = strayBracket.replace(s, "")
        s = leadingDecor.replace(s, "")
        // 5. 空白与首尾标点规整
        s = spaces.replace(s, " ").trim().trim('，', ',', '、', '：', ':', ' ')
        return s.ifBlank { title }
    }
}
