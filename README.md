# MyPlayer

MyPlayer 是一款基于 Kotlin、Jetpack Compose 和 libmpv 的 Android 音视频播放器。当前工程已经从早期脚手架阶段进入可安装、可在设备上验证的播放器阶段。

## 当前状态

- Android 应用使用 Kotlin + Jetpack Compose。
- 通过 JNI/C++ 调用 libmpv，原生 ABI 当前为 `arm64-v8a`。
- GitHub Actions 分别构建 libmpv 原生依赖和 Android APK。
- 已在实体设备上验证本地播放及主要播放器交互；**HTTP/HTTPS 等网络播放仍待专项验证**，不能仅凭 APK 构建成功认定网络协议、TLS 和站点兼容性全部正常。
- 当前 applicationId 为 `com.liuxu1027.myplayer`（CI 构建时 versionCode 自动取构建号，本地构建回退为固定值）。

## 已实现的主要功能

- 本地音视频媒体库、文件浏览和分类入口。
- 播放历史、进度保存与断点续播。
- 字幕轨道选择、外置字幕及字幕样式调整。
- 播放速度、长按临时倍速、画面和音频参数调整。
- 画中画、后台音频播放和播放通知控制。
- 隐藏空间：通过改名隐藏文件并由应用内 PIN 控制入口；新设 PIN 要求 6–8 位，使用带随机盐的 PBKDF2 派生值保存，连续输错会触发递增等待。旧版 PIN 可验证并在成功登录后升级。

### 隐藏空间的安全边界

隐藏空间目前不是加密保险箱：文件通过改名方式隐藏，并没有对文件内容进行加密。具备设备存储访问权限、root 权限或其他文件管理能力的人仍可能访问文件。PIN 哈希使用 PBKDF2 与随机盐，并对连续失败尝试施加临时锁定；这提高了本地 PIN 验证的抗猜测能力，但不能替代文件加密或设备级安全。旧版四位 PIN 在验证成功后会要求升级为至少六位。应用备份已关闭，以避免应用私有目录中的隐藏记录和设置随 Android 备份迁移；这也意味着应用设置不会通过系统备份自动恢复。

### 已知限制

- 缩略图需要 Android 10+：文件页、分类页和首页海报的视频封面使用系统 `ContentResolver.loadThumbnail` 接口（API 29+），Android 6–9 设备只显示播放图标占位，不会生成封面图。这是系统接口限制，不影响播放和其他功能（帮助文档「兼容性说明」同此说明）。

## 构建环境

- Android Gradle Plugin 工程，JDK 17。
- compileSdk / targetSdk：35。
- minSdk：23。
- NDK：`30.0.16248370`。
- CMake：`3.22.1`。
- 原生 ABI：`arm64-v8a`。

本地构建（需要先准备工程要求的原生依赖）：

```bash
gradle :app:assembleDebug
gradle :app:assembleRelease
```

Release 构建必须提供专用签名密钥，缺少密钥或签名参数时会失败，不再使用 Debug 密钥冒充 Release 签名。需要设置环境变量 `RELEASE_KEYSTORE_FILE`、`RELEASE_KEYSTORE_PASSWORD`、`RELEASE_KEY_ALIAS` 和 `RELEASE_KEY_PASSWORD`。

## GitHub Actions

仓库包含两条独立构建链：

1. **Build libmpv native libraries**：使用固定的 mpv-android 上游版本构建 arm64 原生依赖，产出供 APK 工作流使用的 artifact。
2. **Android APK build**：获取原生 artifact，执行 Android lint 和 JVM 单元测试，构建 Debug APK；只有专用 Release 签名密钥及参数可用时才构建并上传 Release APK，并验证 APK 签名。

GitHub Actions Release 签名需要配置以下仓库 Secrets：

- `RELEASE_KEYSTORE_BASE64`
- `RELEASE_KEYSTORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`

未配置签名 Secrets 时，CI 仍会运行 lint、单元测试并构建 Debug APK，但会跳过 Release APK，不会生成 Debug 签名的伪 Release 包。

## 网络播放验证状态

网络播放依赖 libmpv/FFmpeg 实际编译启用的协议、TLS 证书链、服务器行为、重定向、鉴权和站点限制。项目会使用 Android 系统 CA 证书为 libmpv 提供 TLS 信任包，但这不代表所有网络地址或流媒体站点都必然兼容。后续需要分别验证普通 HTTP、HTTPS、重定向、需要请求头/鉴权的直链以及常见容器/流媒体格式。

## 上游与许可

原生依赖基于固定版本的 `mpv-android/mpv-android` 构建。mpv、FFmpeg 及其依赖各自具有许可和配置要求；发布时应随包提供实际依赖及许可清单，并保留上游版权声明。

- 上游项目：https://github.com/mpv-android/mpv-android
- 上游构建说明：https://github.com/mpv-android/mpv-android/blob/master/buildscripts/README.md
