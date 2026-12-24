package com.foolfox.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 阅读设置菜单：顶部工具栏 + 悬浮按钮 + 底部两行面板。 */
@Composable
fun ReaderMenu(
    onDismiss: () -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onPanel: (ReaderPanel) -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // 半透明遮罩，点击空白关闭
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x33000000))
                .clickable(onClick = onDismiss)
        )

        // 顶部工具栏
        PanelTopBar(background = Color(0xFF333333), onBack = onBack, onSearch = onSearch)

        // 底部面板：只显示有实际功能的按钮。
        // 已移除空占位项：亮度、旋转、选取、翻译、听书（点击无任何效果）。
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xFF333333))
                .navigationBarsPadding()
                .clickable(enabled = false) {},
        ) {
            MenuRow(
                listOf(
                    MenuItem("目录") { onPanel(ReaderPanel.DIRECTORY) },
                    MenuItem("跳转") { onPanel(ReaderPanel.JUMP) },
                    MenuItem("字体大小") { onPanel(ReaderPanel.FONT) },
                    MenuItem("主题") { onPanel(ReaderPanel.THEME) },
                    MenuItem("更多") { onPanel(ReaderPanel.MORE) },
                )
            )
        }
    }
}

@Composable
private fun MenuRow(items: List<MenuItem>) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        items.forEach { item ->
            Column(
                modifier = Modifier.clickable(onClick = item.onClick).padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF555555)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(item.label.take(1), color = Color.White, fontSize = 14.sp)
                }
                Text(item.label, color = Color.White, fontSize = 11.sp)
            }
        }
    }
}

private data class MenuItem(val label: String, val onClick: () -> Unit)
