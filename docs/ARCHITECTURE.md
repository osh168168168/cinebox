# 架构说明

## 一句话

三个页面（媒体库 / 订阅源 / 设置）+ 一个播放页，数据层只有「拉取并解析 M3U」和「记住你看过哪」两件事。

## 分层

```
UI 层          MainActivity            PlayerActivity
               ChannelAdapter / SourceAdapter / TvFocus
                 ↓
数据层         PlaylistRepository  →  M3uParser
               SourceStore  HistoryStore  SettingsStore
                 ↓
平台层         HttpURLConnection  |  SharedPreferences  |  Media3 ExoPlayer
```

没有 DI 框架、没有 Room、没有协程。数据量很小（一个源通常几十到几千条），SharedPreferences 存 JSON 完全够用；网络请求走固定线程池，回调统一 post 回主线程。这样整个依赖面只有 Media3，APK 小、审计容易。

## 关键设计取舍

### 1. 解析器写成纯函数

`M3uParser.parse(content, sourceName): List<Channel>` 不碰 Android API，因此可以在 JVM 单测里直接喂字符串。所有容错逻辑（引号内逗号、`#EXTGRP`、纯地址列表）都集中在这一个文件里，有 5 个测试用例守着。

### 2. HLS 媒体播放列表不当列表解析

用户可能直接把一个 `.m3u8` 视频地址当源添加。这时文件里是 `#EXT-X-TARGETDURATION` / `#EXT-X-STREAM-INF` 加一堆分片——如果按普通 M3U 解析，会把每个 `.ts` 分片变成一条「内容」。所以解析器检测到 HLS 标记时返回空列表，由 `PlaylistRepository` 兜底成「整份地址就是一条内容」。

### 3. 每个源一份本地缓存

`cacheDir/playlists/<sourceId>.m3u`，6 小时内直接用，避免每次开机都打一遍远端。网络失败时回退到旧缓存并在界面上标出错误，而不是白屏。

### 4. 续播的判定放在播放器就绪之后

创建播放页时 duration 还拿不到，所以先记住 `pendingResumeMs`，等 `STATE_READY` 拿到真实时长后再判断：
- 小于 5 秒不算（刚点开就退出）
- 距离结尾 15 秒内不算（基本看完了，从头开始）

这条规则写在 `HistoryStore` 和 `PlayerActivity.applyPendingResume()` 两处，改动时注意保持一致。

### 5. 遥控器优先

- 所有可点元素 `focusable`，焦点态由 `TvFocus` 统一做 1.06 倍放大 + 描边。
- 播放页把「画面」和「控制条」当成两个焦点区域：画面态左右键是快进快退，控制条态左右键交给 SeekBar 微调进度。判断依据是 `currentFocus.id`。
- 控制条 5 秒自动隐藏，但焦点停在进度条上时不隐藏（用户可能正在调）。

### 6. 无内容原则

代码里没有任何内置 URL、任何推荐位、任何接口签名。`PlaylistRepository` 只接受用户显式输入的地址。这是项目的立身之本，PR 里加默认源会被拒。

## 数据流：从添加源到播放完成

```
用户输入 URL
  → SourceStore.add()          写入 SharedPreferences
  → PlaylistRepository.load()  线程池抓取 → 解码(UTF-8/GBK 兜底) → M3uParser
  → ChannelAdapter.submit()    刷新网格
  → 用户按 OK
  → PlayerActivity.start()     Intent 带上 url + title
  → ExoPlayer 播放
  → onStop()                   HistoryStore.save(位置, 时长)
```

## 已知技术债

- `MainActivity` 一个类管三页，页面多了应该拆成 Fragment 或独立 View。
- `PlaylistRepository` 的结果回调是裸函数类型，没有取消机制；退出页面后靠 `isFinishing` 挡。
- 源刷新是全量刷新，源很多时（>10）会并发抓取，没有队列限流。
- 没有本地文件导入，`ContentResolver`/SAF 那条路还没写。

这些都在 [路线图](../README.md#路线图) 里。
