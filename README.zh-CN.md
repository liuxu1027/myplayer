# MyPlayer

[English](README.md)

MyPlayer 是一款基于 Kotlin、Jetpack Compose 和 libmpv（经 mpv-android / FFmpeg）的 Android 音视频播放器。以本地媒体为主：媒体库与分类、断点续播、字幕、手势、画中画、后台播放，界面中英双语。

## 下载

APK 在 [GitHub Releases](https://github.com/liuxu1027/myplayer/releases/latest) 下载。

- Android 6.0+（minSdk 23），**仅 arm64-v8a**
- 视频缩略图需要 Android 10+（系统 `ContentResolver.loadThumbnail` 接口）；Android 6–9 显示播放图标占位，不影响播放。

## 功能

- 本地媒体库、文件浏览与分类（电影 / 电视剧 / 音频 / 其他）
- 播放历史与断点续播，从媒体列表打开同样续播
- 字幕轨道、外置字幕（同名字幕自动加载）与字幕样式调整
- 播放速度、长按临时倍速、画面与音频参数调整
- 手势：横滑快进/快退带预览，竖滑调音量/亮度
- 播放锁屏，换手时防误触
- 画中画、后台播放与播放通知控制
- 中英双语界面（跟随系统，或在设置里选）
- 隐藏空间：文件改名隐藏，应用内 PIN 控制入口（6–8 位，带随机盐的 PBKDF2 保存，连续输错递增等待）

### 隐藏空间的安全边界

隐藏空间**不是加密保险箱**：文件通过改名隐藏，内容没有加密。具备存储访问、root 或其他文件管理能力的人仍可能访问文件。PIN 哈希与输错锁定只是提高本地猜测 PIN 的成本，不能替代文件加密或设备级安全。应用备份已关闭，隐藏记录和设置不会随 Android 备份迁移，设置也不会自动恢复。

### 网络播放

HTTP/HTTPS 直链播放已在实体设备上验证，但兼容性取决于 libmpv/FFmpeg 编译启用的协议、TLS、重定向、鉴权和站点限制，不保证所有网络地址或流媒体站点都能播。

## 构建

- JDK 17，compileSdk / targetSdk 35，minSdk 23
- NDK `30.0.16248370`，CMake `3.22.1`，ABI `arm64-v8a`
- 原生 libmpv 来自固定版本的 [mpv-android](https://github.com/mpv-android/mpv-android) 构建；先准备原生依赖，再：

```bash
gradle :app:assembleDebug
gradle :app:assembleRelease
```

Release 构建必须提供专用签名密钥（`RELEASE_KEYSTORE_FILE`、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`），缺少时直接失败，不会用 Debug 密钥冒充。GitHub Actions 分别构建 libmpv 与 APK；未配置签名 Secrets 时 CI 仍跑 lint 与单元测试并构建 Debug APK，但不发布 Release 包。

Fork 后同样可以用 GitHub Actions 构建出同样的播放器；注意签名是你自己的，装不上覆盖官方版本，需先卸载，或配好自己的签名 Secrets 再发版。

## 许可

MyPlayer 以 [GNU 通用公共许可证 v3.0](LICENSE) 发布。播放核心经 mpv-android 使用 libmpv/FFmpeg；mpv、FFmpeg 及其依赖各自保留其许可与版权声明。

- 上游项目：https://github.com/mpv-android/mpv-android
- 上游构建说明：https://github.com/mpv-android/mpv-android/blob/master/buildscripts/README.md
