# TVBox TV 版

这是独立的 TV 工作区，维护原版 TV 包名 `com.github.tvbox.osc`，面向遥控器和 Android TV/车载大屏使用。当前分支是 `feature/tv-dev32-enhance`，基于上游 `dev` 提交 `712fbd3`。

## 当前版本

- 版本：`1.1.4` / `versionCode 11`
- 正式 TV 包：`java32`，仅 `armeabi-v7a`
- MuMu 测试包：`java`，包含 `armeabi-v7a + arm64-v8a`
- 签名：`~/.android/debug.keystore`
- R2 更新地址：<https://dl.736.de5.net/tvbox-tv/latest.json>
- 当前线上 APK：<https://dl.736.de5.net/tvbox-tv/tvbox-tv-1.1.4-java32.apk>
- 交付细节和验收记录见 [delivery/README-TV-dev32.md](delivery/README-TV-dev32.md)。

## 构建

使用 JDK 17、Gradle 7.5、`D:\HermesData\gradle-tiers`，离线构建两个 Java 变体：

```powershell
$env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-17.0.20.8-hotspot'
$env:GRADLE_USER_HOME='D:\HermesData\gradle-tiers'
& 'D:\gradle-7.5\gradle-7.5\bin\gradle.bat' :app:assembleJava32Release :app:assembleJavaRelease --rerun-tasks --console=plain --offline
```

产物分别是：

- `app/build/outputs/apk/java32/release/TVBox_release-java32.apk`
- `app/build/outputs/apk/java/release/TVBox_release-java.apk`

Release APK 未签名。发布前必须执行 zipalign、apksigner，并核对包名、versionCode、ABI、证书摘要和 SHA-256。

## 播放页功能

播放页按一次 MENU 进入完整播放菜单：选集、播放增强、滤镜、超分辨率、运动补帧、音效、高级设置、画面比例、播放速度、播放器、字幕和屏显。弹窗自己处理 DPAD、OK 和返回键。

播放控制条保留滤镜、超分、运动补帧、音效对比和播放增强独立入口。高级设置包含播放增强、音效、音效对比、默认播放器、解析 WebView、窗口预览、订阅缓存和更新渠道。车机专属 PCM 增益、DRC 和返回组件不放入 TV 端。

滤镜、超分和补帧通常在下次起播生效；音效和音效对比支持立即更新。MuMu 可以验证菜单、弹窗和 GL/音频接线，但不能代替真实 B01 的画面收益、车机网络和听感验收。

## 配置格式

编辑默认配置时，站点、解析器、直播和规则使用以下 JSON 结构：

```json
{
  "spider": "./your.jar",
  "wallpaper": "./api/img",
  "sites": [],
  "parses": [],
  "hosts": [
    "cache.ott.ystenlive.itv.cmvideo.cn=base-v4-free-mghy.e.cdn.chinamobile.com",
    "cache.ott.bestlive.itv.cmvideo.cn=ip"
  ],
  "lives": [],
  "rules": [],
  "doh": [
    {"name": "腾讯", "url": "https://doh.pub/dns-query"},
    {"name": "阿里", "url": "https://dns.alidns.com/dns-query"},
    {"name": "360", "url": "https://doh.360.cn/dns-query"}
  ]
}
```

采集接口类型：`0=xml`、`1=json`、`3=jar`、`4=remote`；解析类型：`0=嗅探`、`1=解析直链`。首次启动会写入内置默认订阅，避免没有配置时首页永久为空。

## 发布和验收

R2 发布脚本位于车机工作区 `tvboxos-car-2880/tools/publish_r2.ps1`。发布 notes 必须说明 TV 版本和用户可见变化，发布后回读 `latest.json` 与 APK 的大小、SHA-256 和 versionCode。

MuMu 验收使用 `java` 测试包；正式发布使用纯 32 位 `java32` 包。MuMu 的 UIAutomator 可能在写出 XML 后段错误，必须以新 XML、目标 PID、截图和 logcat 区分工具异常与应用崩溃。MuMu 也不能证明真实 B01 的 OEM 行为。

当前 1.1.4 已完成构建、签名、R2 发布、真实详情页进入、MENU 完整菜单和增强设置入口验收。HLS 连续播放受 MuMu 代理/TLS 连接关闭影响，运动补帧菜单最后一次点选曾触发 MuMu 实例退出；这些边界记录在交付文档中，不作为产品功能通过依据。
