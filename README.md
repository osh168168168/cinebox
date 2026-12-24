<div align="center">

<img src="docs/assets/banner.svg" alt="CineBox" width="760">

**CineBox · 影匣**

一个只做播放的开源 Android TV / 电视盒子播放器

[![Android CI](https://github.com/osh168168168/cinebox/actions/workflows/android.yml/badge.svg)](https://github.com/osh168168168/cinebox/actions/workflows/android.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![minSdk](https://img.shields.io/badge/minSdk-21-brightgreen.svg)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.8-7F52FF.svg)](https://kotlinlang.org)

</div>

---

## 这是什么

CineBox 是一个**空壳播放器**：不内置任何影视资源，也不附带任何默认内容源。它只负责把你自己拥有的 M3U / M3U8 播放列表拉下来、展示成遥控器能舒服操作的网格，然后用 ExoPlayer 播放。

市面上很多电视端 App 越做越重：开机自启、后台推送、来路不明的推荐位、要求登录和手机号。CineBox 反着来——只写播放需要的代码，权限只留「网络」和「网络状态」，不收集任何数据，全部源码可审计。

> 适用场景：自建 IPTV / 家庭媒体服务器 / 公开授权的直播流 / 你自己录制的片源。
> **不提供、不索引、不托管任何影视内容。** 详见 [免责声明](#免责声明)。

## 功能

| 能力 | 说明 |
| --- | --- |
| M3U 订阅 | 添加多个 http/https 播放列表，本地缓存 6 小时，支持手动强刷 |
| 兼容常见写法 | `#EXTINF` 属性、`#EXTGRP`、带逗号的名称、纯地址列表、HLS 媒体播放列表 |
| 播放内核 | AndroidX Media3 / ExoPlayer，支持 HLS、MP4、TS 等常见网络流 |
| 遥控器优先 | 焦点放大高亮、左右键 ±10 秒、控制条 5 秒自动隐藏、媒体键支持 |
| 续播 | 记录每条内容的播放位置，下次自动接着播 |
| 播放控制 | 字幕开关、画面比例（适应 / 裁边 / 拉伸）、进度条拖动与按键微调 |
| 手机添加源 | 在手机浏览器把 m3u 链接「分享到 CineBox」，自动填好输入框 |
| 轻 | 无广告、无统计、无账号、无第三方 SDK，Debug 包约 4–5 MB |

## 安装

**方式一：下载 APK**

到 [Releases](https://github.com/osh168168168/cinebox/releases) 下载最新的 `CineBox-x.y.z.apk`；还没发版时，到 [Actions](https://github.com/osh168168168/cinebox/actions) 打开最新一次成功的构建，下载 `CineBox-debug` 产物。拿到后拷到 U 盘插电视安装，或者用 adb：

```bash
adb connect 192.168.1.x:5555   # 电视需先打开「网络调试」
adb install -r CineBox-1.0.0.apk
```

**方式二：自己编译**（见[从源码构建](#从源码构建)）

系统要求：Android 5.0（API 21）及以上。电视盒子、Android TV、手机、平板都能装。

## 添加内容源

三种方式，任选：

1. **应用内**：`订阅源 → 添加订阅源`，填名称（可留空）和 m3u 地址。
2. **手机分享**：手机浏览器打开 m3u 链接 → 分享 → 选 CineBox，地址会自动填入。
3. **adb 直推**：

   ```bash
   adb shell am start -a android.intent.action.VIEW -d "http://example.com/list.m3u"
   ```

支持的格式示例：

```m3u
#EXTM3U
#EXTINF:-1 tvg-id="news" tvg-logo="http://example.com/news.png" group-title="新闻",示例新闻台
http://example.com/live/news.m3u8
#EXTINF:5400 group-title="电影",示例电影
http://example.com/vod/movie.mp4
```

## 遥控器操作

**主界面**

| 按键 | 作用 |
| --- | --- |
| 上下 / 左右 | 移动焦点（左侧导航 ↔ 内容区） |
| OK | 打开选中的源 / 播放选中的条目 |
| 返回 | 退出应用 |

**播放页**

| 按键 | 作用 |
| --- | --- |
| OK | 显示控制条；控制条已显示时为播放 / 暂停 |
| 左 / 右 | 快退 / 快进 10 秒（焦点在进度条上时为微调进度） |
| 下 | 进入控制条按钮区 |
| 上 | 从按钮区回到画面 |
| 返回 | 先隐藏控制条，再按一次退出（自动保存进度） |
| 媒体键 | 播放暂停 / 快进 / 快退 |

## 从源码构建

需要：

- JDK 11 或 17
- Android SDK Platform 33 + Build-Tools 33
- Gradle 7.6（本仓库不提交 `gradle-wrapper.jar` 这个二进制文件，所以用本机 Gradle；也可以自己生成 wrapper，见下）

```bash
git clone https://github.com/osh168168168/cinebox.git
cd cinebox
echo "sdk.dir=/path/to/Android/Sdk" > local.properties

gradle :app:assembleDebug          # 产物：app/build/outputs/apk/debug/
gradle :app:testDebugUnitTest      # M3U 解析单元测试

# 想用 wrapper 的话，先生成一次：
gradle wrapper --gradle-version 7.6 && ./gradlew :app:assembleDebug
```

打 Release 包需要自备签名配置（`signingConfigs`），本地只跑 Debug 就够了。

## 项目结构

```
app/src/main/java/com/cinebox/tv/
├── CineBoxApp.kt              Application 入口
├── MainActivity.kt            媒体库 / 订阅源 / 设置三页
├── PlayerActivity.kt          播放页与遥控器按键
├── data/
│   ├── Models.kt              Source / Channel / PlayRecord
│   ├── M3uParser.kt           M3U 解析（纯函数，可单测）
│   ├── PlaylistRepository.kt  抓取 + 缓存 + 解析调度
│   ├── SourceStore.kt         订阅源持久化
│   ├── HistoryStore.kt        续播记录
│   └── SettingsStore.kt       应用设置
└── ui/
    ├── ChannelAdapter.kt      媒体库网格
    ├── SourceAdapter.kt       源列表
    └── TvFocus.kt             焦点动效与时间格式化
```

更细的数据流与设计取舍见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

## 技术栈

- Kotlin 1.8.22 / Java 8 字节码
- Android Gradle Plugin 7.4.2 + Gradle 7.6
- AndroidX Media3（ExoPlayer）1.1.1
- minSdk 21 / targetSdk 33 / compileSdk 33
- 除 Media3 外**没有第三方运行时依赖**，持久化用 SharedPreferences + `org.json`

## 路线图

- [ ] 本地文件夹（SAF）导入与本地媒体库
- [ ] 按 group 分组筛选 + 搜索
- [ ] 音轨切换、多字幕轨选择
- [ ] 自定义 User-Agent / 请求头（部分源需要）
- [ ] 手机竖屏布局与触屏优化
- [ ] 英文界面

想加功能？开 [Issue](https://github.com/osh168168168/cinebox/issues) 或直接提 PR，规则见 [CONTRIBUTING.md](CONTRIBUTING.md)。

## 免责声明

1. CineBox **不提供、不索引、不托管、不分发任何影视内容或内容源**，仓库与安装包中不含任何默认播放列表。
2. 你需要自行准备并对自己添加的播放列表负责——包括是否拥有合法的观看权。
3. 请遵守你所在地区的版权法律与流媒体服务条款。因使用本软件产生的任何法律责任由使用者承担。
4. 本项目与任何电视台、流媒体平台、硬件厂商均无关联。
5. 项目按 Apache-2.0「按原样」提供，不附带任何担保。

## 许可

[Apache License 2.0](LICENSE) © 2026 CineBox contributors

## 致谢

- [AndroidX Media3 / ExoPlayer](https://github.com/androidx/media) —— 播放内核
- [Noto Sans CJK](https://fonts.google.com/noto) —— 视觉稿字体
- 所有提交 Issue 和 PR 的人
