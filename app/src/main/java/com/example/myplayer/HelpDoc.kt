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
import androidx.compose.ui.unit.sp

private data class HelpSection(val title: String, val body: String)

private val helpSections = listOf(
    HelpSection(
        "先说一句",
        "这里每一项改完立刻生效，也都会记住，下次打开同一个视频还在。不确定就别动，" +
            "画面弹窗底下有「恢复默认画面」「恢复默认高级画面」，一键回到出厂设置。"
    ),
    HelpSection(
        "基础画面：亮度 / 对比度 / 饱和度 / 伽马 / 色调",
        "五条滑块都是 -100 到 100，0 是不动。亮度是整体提亮变暗；对比度拉开亮暗差距，" +
            "太高暗部会死黑、亮部会过曝；饱和度是颜色浓淡，太高会艳得发假；伽马主要动中间调，" +
            "提伽马暗部细节多一点、画面发灰，降伽马对比更硬；色调是整体往红绿方向偏，" +
            "一般片子不用动，偏色的老片可以微调回来。"
    ),
    HelpSection(
        "基础画面：铺满、旋转、去隔行、去色带、锐化",
        "铺满（0–1）是按比例裁掉画面边缘来填满屏幕，0 不裁，越大裁得越多，黑边片想满屏用它，" +
            "代价是损失画面内容。旋转 0°/90°/180°/270° 是转视频本身，拍歪了的视频用它，" +
            "跟转屏幕不是一回事。去隔行只对老电视录像、DVD 这类隔行片源有用，普通片子开着没意义。" +
            "去色带是抹掉大面积渐变里的一层层色阶，动画片的天空、夜景渐变最明显。" +
            "锐化 0–1.5，0 是关，拉高边缘更利，但太高会出白边和噪点，一般 0.3–0.6 就够了。"
    ),
    HelpSection(
        "高级画面：HDR 色调映射",
        "只对 HDR 片源（HDR10 / HLG 这类）起作用，普通 SDR 片子改了也没变化。" +
            "色调映射算法是把 HDR 的高亮压进手机屏幕能显示的范围：自动就是 mpv 自己选，" +
            "hable、mobius、reinhard、bt.2390、spline 是不同压法，bt.2390 最接近标准，" +
            "clip 最粗暴（直接截掉高光），linear 最平。色域映射是颜色超出屏幕色域时怎么处理，" +
            "perceptual（感知）整体压、颜色关系保得最好，relative（相对）保饱和、容易溢出，" +
            "saturation（饱和）最艳，clip 直接截。目标峰值亮度是告诉 mpv 你的屏幕最亮多少 nit，" +
            "自动就行；手动填就按屏幕标称值来，填大了高光发灰、填小了高光死白。" +
            "「按每帧实际亮度算峰值」是每帧单独算，亮暗变化大的片子过渡更顺，但更费电。"
    ),
    HelpSection(
        "高级画面：缩放",
        "视频分辨率和屏幕分辨率不一致时，靠这三组算法补像素或扔像素。" +
            "放大算法是小图放大到屏幕：双线性最快最糊，bicubic_fast 是折中，" +
            "lanczos、spline36、spline64 越来越锐、也越来越吃性能，ewa_lanczossharp 最锐。" +
            "缩小算法是大图缩小到屏幕，选法同理。色度缩放只管颜色层，分辨率本来就只有亮度的一半，" +
            "一般跟放大算法选一样的就行。三个线性光开关（sigmoid、linear 放大、linear 缩小、修正缩小）" +
            "是换个更讲究的数学方式算，边缘光晕和锯齿会少一点，但更费电，手机上默认关着就好，" +
            "觉得放大后边缘发白再一个一个试。"
    ),
    HelpSection(
        "高级画面：平滑运动（插帧）",
        "插帧是把 24/25 帧的片子补帧到接近屏幕刷新率，运动看起来更顺滑，" +
            "代价是费电发热，开关上也写了。插帧算法 oversample 是默认的省电做法，" +
            "linear、catmull、mitchell 是更精细的算法，顺滑更好、也更耗电。" +
            "画面同步方式默认是「音频」，意思是画面跟着声音走；display-resample / display-vdrop 这类" +
            "是让画面去贴合屏幕刷新率，插帧开着才有意义。普通看片不用开插帧，" +
            "只有觉得 24 帧拖影明显时再开。"
    ),
    HelpSection(
        "高级画面：降噪",
        "hqdn3d 是时空降噪，空间强度（0–10，默认 4）管单帧里的噪点，" +
            "时间强度（0–10，默认 6）管帧与帧之间的噪点。老片、压得狠的片子噪点多，" +
            "开 3–5 就能干净不少；太高会把细节一起抹掉，画面变油画。" +
            "gradfun 是去色带滤镜，跟基础画面的去色带是一回事，这里可以调强度（0.5–4，默认 1.2），" +
            "动画渐变色块分层明显时开，强度 1–2 够用。"
    ),
    HelpSection(
        "高级画面：色彩管理",
        "输出电平：自动就行；片子发灰（黑不黑、白不白）时试试「全」，反过来发黑就试「有限」。" +
            "抖动位数：自动就行，8 位屏选 8、10 位屏选 16 也行，作用是抹掉色阶断层。" +
            "目标色域：告诉 mpv 按哪个色域标准出颜色，bt.709 是普通片，bt.2020 是 HDR / 广色域片，" +
            "dci-p3 是苹果系设备常用的广色域，自动一般能认对。" +
            "目标传输曲线：bt.1886 / srgb / gamma2.2 是 SDR 的几种 gamma，pq、hlg 是 HDR 的曲线，" +
            "linear 是线性光；跟片源对不上会整体偏亮或偏暗，自动就行。"
    ),
    HelpSection(
        "高级画面：ICC 校准",
        "「自动用屏幕 ICC 校准」是让 mpv 自己去读系统的屏幕色彩配置文件，" +
            "安卓上一般读不到，等于没效果。想手动校准就点「选择 ICC 文件」，" +
            "从电脑 C:\\Windows\\System32\\spool\\drivers\\color 里拷一个标准文件（比如 sRGB IEC61966-2.1.icm）" +
            "到手机上选它就行；手机厂商不提供每块屏的 ICC 文件，网上别人同型号的也只能参考，" +
            "真正按自己这块屏定制的 ICC 要用校色仪实测才做得出来。"
    ),
    HelpSection(
        "高级画面：裁剪",
        "四边各 0–20%，裁掉画面边缘的黑边、台标、水印边。跟「铺满」的区别：" +
            "铺满是等比裁到填满屏幕，裁剪是你自己指定每边裁多少。裁完画面比例会变，" +
            "想恢复就把四个滑块都拉回 0，或点「恢复默认高级画面」。"
    ),
    HelpSection(
        "高级画面：截屏",
        "格式 png / jpg / webp：png 无损、文件大；jpg 有损、文件小，" +
            "质量滑块 0–100，默认 90；webp 居中。png 压缩率 0–9，默认 7，" +
            "数字越大文件越小、保存越慢，画质不受影响。命名模板留空用默认，" +
            "想自己定就填模板：%f 是视频名，%w 是宽，%h 是高，%t 是时间戳，" +
            "比如 %f_%t 就是「视频名_时间戳」。截屏存在 Pictures/Screenshots。"
    ),
    HelpSection(
        "mpv.conf：怎么写",
        "设置页「mpv.conf 高级参数」里打开，就是个文本框，一行一个「参数=值」，" +
            "# 开头是注释，保存后下次打开播放器生效。编辑器里自带的例子就是 hwdec=auto-safe、sub-scale=1.0。" +
            "加载顺序是：先读 mpv.conf，再应用界面里的设置，所以同一个参数，界面里的值会盖掉 mpv.conf 里的。" +
            "想靠 mpv.conf 改某个参数，先确认界面里没有这个设置，不然白写。"
    ),
    HelpSection(
        "mpv.conf：解码",
        "hwdec 是硬解方式：auto-safe（默认，自动挑安全的硬解）、mediacodec（安卓硬解）、" +
            "mediacodec-copy（硬解后拷回内存，慢但兼容好）、no（纯软解）。界面「解码方式」就是管这个，" +
            "自动 / 硬件解码 / 软件解码分别对应 auto-safe / mediacodec-copy / no，写了也会被界面盖掉。" +
            "另外注意：mkv 和 webm 在这台播放器上是强制软解的，mpv.conf 里写 hwdec 也会被盖掉，" +
            "这是为了避开硬解的花屏，seek 时闪黑屏/马赛克也是这个原因。" +
            "vd-lavc-threads 是软解线程数，如 4、8，软解卡的时候可以加；" +
            "vd-lavc-dr 是直接渲染，yes/no，软解时开能省一次拷贝；" +
            "hwdec-codecs 是只对哪些编码用硬解，如 h264,hevc,av1，某个编码硬解花屏时用它排除。"
    ),
    HelpSection(
        "mpv.conf：视频输出",
        "vo 注意：改了没用。初始化时已经固定成 gpu，mpv.conf 是初始化后才读的，改不了，" +
            "想换渲染器得改 native 代码。gpu-api 同理，也是初始化时定的。" +
            "framedrop 是掉帧：no（默认，不丢）、vo（显示跟不上就丢）、decoder（解码跟不上就丢）、" +
            "decoder+vo（都丢）。低端机播 4K 卡的时候可以试 vo。" +
            "fbo-format 是帧缓冲格式，如 rgba16f（高色深输出），一般不用动。" +
            "video-sync、interpolation、tscale、dither-depth、deband 都已经在界面里了，" +
            "mpv.conf 里写了会被界面盖掉。"
    ),
    HelpSection(
        "mpv.conf：音频",
        "ao 是音频输出：audiotrack（默认，安卓系统输出）、opensles（老接口）、null（静音测试用）。" +
            "audio-channels 是声道：auto（默认）、stereo（强制立体声）、5.1 等；" +
            "多声道片子在双声道耳机上声音小，可以试 stereo。" +
            "audio-samplerate 是输出采样率，如 44100、48000，一般 auto 就行。" +
            "audio-pitch-correction 是变速不变调，yes（默认）/no，关掉变速时音调会跟着变。" +
            "audio-normalize-downmix 是多声道混成立体声时归一化，yes/no，人声太小可以开。" +
            "volume、audio-delay、af（音效滤镜）都已经在界面（声音）里了，mpv.conf 里写了会被界面盖掉。"
    ),
    HelpSection(
        "mpv.conf：字幕",
        "sub-codepage 是字幕编码，如 utf-8、gbk。外挂字幕乱码时试 gbk，中文老片常见。" +
            "sub-delay 是字幕整体延迟，单位秒，负数是提前、正数是延后，如 sub-delay=0.5。" +
            "sub-fix-timing 是修正字幕时间，yes/no，时间轴错乱的字幕可以试。" +
            "sub-ass-override 是 ASS 特效：no（原样）、scale（只缩放字体）、force（强制用播放器样式）、" +
            "strip（去掉特效）。ASS 字幕样式太花想统一时用 force。" +
            "sub-font、sub-scale、sub-pos、secondary-sid（第二字幕）都已经在界面（字幕设置）里了，" +
            "mpv.conf 里写了会被界面盖掉。"
    ),
    HelpSection(
        "mpv.conf：网络与缓存",
        "播网上的视频（m3u8、直链）卡的时候调这组。cache 是缓存开关，yes（默认）/no；" +
            "cache-secs 是缓存秒数，如 10，网络卡可以加大；demuxer-max-bytes 是解复用缓存上限，" +
            "如 256MiB，直播、长视频可以加大；demuxer-max-back-bytes 是回退缓存，往回 seek 用的。" +
            "network-timeout 是网络超时，单位秒，默认 0（按系统）。" +
            "user-agent 是请求时带的 UA，有些站要特定的 UA 才给播；referrer 是引用页，" +
            "有些站要对上才给播；http-header-fields 是自定义请求头，如 Cookie、Referer，" +
            "注意别把账号密码写进去。hls-bitrate 是 HLS 选码率，max / min / 数字。" +
            "tls-verify 是校验 HTTPS 证书，yes/no，自签证书的站要关。"
    ),
    HelpSection(
        "mpv.conf：播放行为",
        "loop-file 是单文件循环：no（默认）、inf（无限）、数字（循环次数）；" +
            "loop-playlist 是列表循环，取值一样。speed 是默认播放速度，如 1.25。" +
            "start / end 是默认从第几秒播到第几秒，如 start=10。pause 是打开就暂停，yes/no。" +
            "keep-open 注意：别改。初始化固定 yes，连播（播完自动切下一首）靠它，" +
            "改成 no 会播完就退。save-position-on-quit 是退出保存位置，yes/no，" +
            "界面已经有播放记录了，一般不用。"
    ),
    HelpSection(
        "mpv.conf：其他",
        "osd-level 是 mpv 自己的屏幕提示级别：0（不显示）、1（显示进度等）、2/3（显示更多），" +
            "界面手势提示是另外一套，这个主要管 mpv 自己的 OSD。msg-level 是日志级别，" +
            "如 all=warn（默认）、all=debug（排错时用）。log-file 是日志写到文件，" +
            "如 /sdcard/Download/mpv.log，排错时用——平时看不到 mpv 的日志是因为 JNI 没接回调，" +
            "写文件能看到。"
    ),
    HelpSection(
        "还没核实的一点",
        "ICC 校准（自动和手动选文件）要 mpv 编译时带上 LittleCMS2 才生效，" +
            "这台 mpv 有没有带还没核实。如果选了 ICC 文件画面一点没变，很可能就是没带，" +
            "不是你的文件有问题。"
    ),
    HelpSection(
        "兼容性说明",
        "缩略图需要 Android 10+：文件页、分类页和首页海报的视频封面用的是系统缩略图接口，" +
            "Android 10 以下的设备（Android 6–9）只显示播放图标占位，不会出封面图。" +
            "这是系统接口限制，不影响播放和其他功能。"
    )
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
            Text("‹ 返回", color = PlayerAccent, fontSize = 15.sp)
        }
        Text("帮助文档", color = AppTheme.colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text("画面设置 / 高级画面设置 / mpv.conf 逐项说明", color = AppTheme.colors.text.copy(alpha = .6f), fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text("点标题展开，再点收起", color = AppTheme.colors.text.copy(alpha = .45f), fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        helpSections.forEachIndexed { index, section ->
            val isExpanded = expanded[index] == true
            Row(
                Modifier.fillMaxWidth().clickable { expanded[index] = !isExpanded }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    section.title,
                    color = AppTheme.colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(if (isExpanded) "⌄" else "›", color = PlayerAccent, fontSize = 22.sp)
            }
            if (isExpanded) {
                Text(section.body, color = AppTheme.colors.text.copy(alpha = .85f), fontSize = 14.sp, lineHeight = 21.sp)
                Spacer(Modifier.height(12.dp))
            }
            HorizontalDivider(color = AppTheme.colors.text.copy(alpha = .08f))
        }
    }
}
