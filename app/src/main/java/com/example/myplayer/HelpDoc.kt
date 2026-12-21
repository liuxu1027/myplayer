// 草稿（2026-12-10）：myplayer「帮助文档」内容稿，未接入工程、未推送。
// 用户 2026-12-10 10:25（北京时间）要求：把昨天加的高级画面调校逐项说明，加进菜单，类似“帮助文档”。
// 主聊方案：设置页加“帮助文档”入口，说明文字放新文件 HelpDoc.kt（MainActivity 已接近推送大小上限，不往里塞长文本）。
// 本文件就是那份 HelpDoc.kt 的草稿：直接改名放进 app/src/main/java/com/example/myplayer/ 即可用。
// 接线（MainActivity.kt，行号以 head d088347f + bf1599fe 的本地副本为准）：
//   1. SettingsSection「专业播放」列表（约 873 行）加一项 Triple("?", "帮助文档", "帮助文档")，
//      并把结尾的 if (index != 3) 改成按列表长度判断；
//   2. openSetting（约 382 行）加一支：setting == "帮助文档" 时 settingsPage = "helpdoc"；
//   3. 设置页 when (settingsPage)（约 494 行）加一支："helpdoc" -> HelpDocPage(..., onBack = { settingsPage = "main" })。
// 内容核对依据：PlayerScreen.kt 高级画面弹窗（约 1290–1373 行）与基础画面（约 1375–1405 行）的实际选项、
// 取值与默认值；默认值全部照代码写，未编造。唯一未核实项已在文末单独标出（ICC 需 LittleCMS2）。
// 2026-12-10 11:54 用户要求再加 mpv.conf 可调参数：已补「mpv.conf」一组小节，依据是 MainActivity
// mpv.conf 编辑器（约 657–686 行，占位示例 hwdec=auto-safe / sub-scale=1.0）与 PlayerScreen 初始化
// 顺序（约 532–581 行：先读 mpv.conf，再应用界面设置，所以界面值会盖掉 mpv.conf 里的同名参数；
// nativeCreate 里写死的 vo=gpu、keep-open=yes 等是初始化前定的，mpv.conf 里改了不生效）。
package com.example.myplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp

private data class HelpSection(val titleRes: Int, val bodyRes: Int)

private val helpSections = listOf(
    HelpSection(R.string.help_s01_title, R.string.help_s01_body),
    HelpSection(R.string.help_s02_title, R.string.help_s02_body),
    HelpSection(R.string.help_s03_title, R.string.help_s03_body),
    HelpSection(R.string.help_s04_title, R.string.help_s04_body),
    HelpSection(R.string.help_s05_title, R.string.help_s05_body),
    HelpSection(R.string.help_s06_title, R.string.help_s06_body),
    HelpSection(R.string.help_s07_title, R.string.help_s07_body),
    HelpSection(R.string.help_s08_title, R.string.help_s08_body),
    HelpSection(R.string.help_s09_title, R.string.help_s09_body),
    HelpSection(R.string.help_s10_title, R.string.help_s10_body),
    HelpSection(R.string.help_s11_title, R.string.help_s11_body),
    HelpSection(R.string.help_s12_title, R.string.help_s12_body),
    HelpSection(R.string.help_s13_title, R.string.help_s13_body),
    HelpSection(R.string.help_s14_title, R.string.help_s14_body),
    HelpSection(R.string.help_s15_title, R.string.help_s15_body),
    HelpSection(R.string.help_s16_title, R.string.help_s16_body),
    HelpSection(R.string.help_s17_title, R.string.help_s17_body),
    HelpSection(R.string.help_s18_title, R.string.help_s18_body),
    HelpSection(R.string.help_s19_title, R.string.help_s19_body),
    HelpSection(R.string.help_s20_title, R.string.help_s20_body),
    HelpSection(R.string.help_s21_title, R.string.help_s21_body)
)

@Composable
fun HelpDocPage(modifier: Modifier = Modifier, onBack: () -> Unit = {}) {
    // 每组独立折叠，默认全收起，点标题展开；状态只在页面内记，不持久化
    val expanded = remember { mutableStateMapOf<Int, Boolean>() }
    Column(
        modifier
            .fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(Modifier.fillMaxWidth().clickable { onBack() }.padding(vertical = 8.dp)) {
            Text(stringResource(R.string.help_back), color = PlayerAccent, fontSize = 15.sp)
        }
        Text(stringResource(R.string.help_title), color = AppTheme.colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.help_subtitle), color = AppTheme.colors.text.copy(alpha = .6f), fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.help_hint), color = AppTheme.colors.text.copy(alpha = .45f), fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        helpSections.forEachIndexed { index, section ->
            val isExpanded = expanded[index] == true
            Row(
                Modifier.fillMaxWidth().clickable { expanded[index] = !isExpanded }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(section.titleRes),
                    color = AppTheme.colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(if (isExpanded) "⌄" else "›", color = PlayerAccent, fontSize = 22.sp)
            }
            if (isExpanded) {
                Text(stringResource(section.bodyRes), color = AppTheme.colors.text.copy(alpha = .85f), fontSize = 14.sp, lineHeight = 21.sp)
                Spacer(Modifier.height(12.dp))
            }
            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .08f))
        }
    }
}
