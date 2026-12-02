# TV 版（dev / java32 基线）交付说明

## 基线
- 仓库分支：`feature/tv-dev32-enhance`，基于上游 `dev` 提交 `712fbd3`。
- flavor：`java32`（仅 `armeabi-v7a`，含 `LEANBACK_LAUNCHER` + banner）。
- 包名：`com.github.tvbox.osc`（原版，可与存量 TV 版直接覆盖升级）。
- 当前版本：`1.1.4` / `versionCode 11`。

历史版本：

| 版本 | vc | 变更 |
| --- | --- | --- |
| 1.1.0 | 7 | 改用 dev 32 位基线；设置页三项增强；应用内更新（R2） |
| 1.1.1 | 8 | 修更新弹窗内容为空；下载超时放宽到 300s；R2 不走 gh 镜像；已下载包复用 |
| 1.1.2 | 9 | 播放页增强入口；爱动漫 JS 修复；启动自动检查更新 |
| 1.1.4 | 11 | 对齐车机 r103 播放入口；MENU 完整播放菜单；高级设置；滤镜/超分/补帧/音效对比独立入口 |

## r103 TV 对齐

播放页按一次遥控器 MENU 直接打开完整菜单，包含：选集、播放增强、滤镜、超分辨率、运动补帧、音效、高级设置、画面比例、播放速度、播放器、字幕、屏显。弹窗自己接管 DPAD、OK 和返回键。

控制条保留独立入口：滤镜、超分、运动补帧、音效对比和原有播放增强。高级设置包含播放增强、音效、音效对比、默认播放器、解析 WebView、窗口预览、订阅缓存和更新渠道；车机专属 PCM 增益、DRC、返回组件不带入 TV。

- clean build：`:app:assembleJava32Release :app:assembleJavaRelease --rerun-tasks --offline` 成功。
- 测试包已安装到 MuMu vm0，回读包名 `com.github.tvbox.osc`、`versionName 1.1.4`、`versionCode 11`、`primaryCpuAbi arm64-v8a`。
- 播放页真实进入 `DetailActivity`，MENU fresh UI XML 显示完整 13 项菜单；DPAD 下移到“高级设置”并 OK 后显示高级设置行。
- 通过菜单触发并实测显示：播放增强五行弹窗、滤镜选择、超分档位选择；ExoPlayer 初始化和 `GlEnhance` surface/runtime_config 接线日志均出现，未出现目标进程 Java FATAL。
- 最终签名包：Java32 `19,761,299` bytes，SHA-256 `AFB51C478D8277F3C151D64AD6B52E7968EEABF7497F0383BE117D105267207F`；arm64 测试包 `33,364,254` bytes，SHA-256 `509F6B182B7463A0572D094C78E6FA9ED6266D2433CF8E32745969FE5B82A888`；证书 SHA-256 `2FEB63C511CD725795CADC8FA890F9CBC754FE59C0BBFE0787AC33F94F44FA9C`。
- MuMu 真实 HLS 播放在 ExoPlayer 初始化和 GL 接线后受到设备代理/TLS `SSLHandshakeException: connection closed` 阻塞，自动切换 IJK；这轮没有把连续播放或增强视觉收益宣称为通过。
- MuMu 在继续点选运动补帧菜单行时整体退出，NemuShell 报 `vm not running`，logcat 未见 TVBox Java FATAL。音效和运动补帧菜单的最后一次弹窗证据因此未完成；源码入口、设置页保存和播放增强聚合弹窗已确认。



## 构建
```powershell
$env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-17.0.20.8-hotspot'
$env:GRADLE_USER_HOME='D:\HermesData\gradle-tiers'
& 'D:\gradle-7.5\gradle-7.5\bin\gradle.bat' :app:assembleJava32Release :app:assembleJavaRelease --rerun-tasks --console=plain --offline
```
产物：`app/build/outputs/apk/java32/release/TVBox_release-java32.apk`（正式 32 位）和 `app/build/outputs/apk/java/release/TVBox_release-java.apk`（MuMu 同源测试包，均未签名）。

签名（debug.keystore，证书 SHA-256 `2FEB63C5…FA9C`，与车机版同源）：
```powershell
$bt='C:\Users\WIN10\AppData\Local\Android\Sdk\build-tools\30.0.3'
& "$bt\zipalign.exe" -f -p 4 TVBox_release-java32.apk aligned.apk
& "$bt\apksigner.bat" sign --ks "$env:USERPROFILE\.android\debug.keystore" --ks-pass pass:android `
  --key-pass pass:android --ks-key-alias androiddebugkey `
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true `
  --out tvbox-tv-<ver>-java32.apk aligned.apk
```

模拟器调试：MuMu 的 abilist 是 `x86_64,arm64-v8a,x86`，装不了纯 32 位包，
用 `:app:assembleJavaRelease`（armv7+arm64）做同源测试包，其余逻辑完全一致。

## 更新通道
- R2：`https://dl.736.de5.net/tvbox-tv/latest.json`，APK 对象 `tvbox-tv/tvbox-tv-<ver>-java32.apk`。
- 发布：`tools\publish_r2.ps1 -Project tvbox-tv -Version <ver> -VersionCode <n> -Apk <apk> -Notes "…"`（在 `tvboxos-car-2880` 仓库）。
- GitHub Release 仅兜底，tag 前缀 `tv-v`。
- 校验：包名 + versionCode + 签名摘要 + SHA-256。

## 播放增强（1.1.2 起）
入口两处，同一个弹窗（`VideoEnhanceDialog`）：
- 播放页控制条最前面的「增强」按钮
- 设置页「播放增强」行（另有独立「音效」行）

弹窗五行，遥控器操作（弹窗自己接管按键，不依赖 View 焦点）：

| 行 | 档位 | 生效时机 |
| --- | --- | --- |
| 画面滤镜 | 原画/臻彩/自然/影院/鲜艳/柔和/明亮/暖色/动漫·暗光/日间/清透 | 下次起播 |
| 超分辨率 | 关闭 / SGSR1 / FSR / Anime | 下次起播 |
| 运动补帧 | 关闭 / Oversample / 4帧 Cubic / Safe-Flow | 下次起播 |
| 音效 | 关闭 / 影院 / 重低音 / 3D环绕 / HiFi / 人声 / 动漫三档 | 立即 |
| 音效对比 | 增强音效 / 原始声音 | 立即 |

操作：上下换行、左右改值、OK 等价右移一位、返回关闭。改动即时写偏好，无需保存。

音效链路：`AudioEffectController`（Equalizer + BassBoost + Virtualizer +
LoudnessEnhancer，500ms 渐变）挂在 ExoPlayer 的 audioSessionId 上；
换集/换引擎后会话变化会在 `STATE_PLAYING` 重挂，`apply()` 对同会话同档位幂等短路。
A/B 对比只释放/重建效果链，不动已保存档位。

## 订阅与 jar
- 首次安装无订阅时自动写入内置默认源，避免首页永久空白。
- `spider.jar` 的 jsDelivr 地址还原成 raw，再按镜像级联下载（镜像优先、直连兜底）。
- 镜像只对 GitHub 域名生效，R2/自建域名不套 gh 代理。
- `assets/js/lib/net.js` 用带同步 `net` 对象的版本：JS 站点普遍写 `await net.json(...)`，
  缺 `net` 会直接 ReferenceError。同步是刻意的 —— QuickJS 只在 Java→JS
  调用栈上排 promise job，async 版会让 `await` 挂死。

## 已实测（MuMu 1.1.4 测试包，vc11）
- 清空数据首启：自动写入内置默认订阅（jsDelivr 文本 384~939ms）→ 站点列表 → `spider.jar` 经镜像级联下载（`gh-proxy.com`）→ 首页出豆瓣卡片。
- 播放增强弹窗：五行全部渲染；DPAD 上/下换行、右移把超分从「关闭」切到「标准全能 (SGSR1)」、补帧切到「高阶时域 (4帧 Cubic)」、音效切到「影院」；返回键关闭后设置页摘要同步。
- 历史自动更新回归：vc7 测试包启动时出现 `TvAutoUpdate: prompting vc=9`，弹窗显示版本、notes 和安装包大小；vc9 对线上 vc9 静默。
- 历史发布链路回归：1.1.0/1.1.1 版本完成下载、校验和安装器唤起（19MB 包 196s 下完，`verify ok vc=… sig=2FEB63C511CD7257`）；当前发布使用本页 R2 流程。

## 当前阻塞与边界
- 实际播放画面与超分/补帧/滤镜的视觉收益需要稳定片源和真实车机听感/画面证据；本轮 MuMu 的 HLS 请求被代理/TLS `connection closed` 阻塞。
- 爱动漫端到端仍受本地静态服务 `unexpected end of stream` 阻塞；修复依据是 APK 内 `net.js` 含 `const net = {`、`json(url`、`globalThis.net`，而旧版无 `net` 定义。
- MuMu 在继续点选运动补帧菜单行时整体退出，NemuShell 报 `vm not running`，logcat 未见 TVBox Java FATAL；音效和运动补帧菜单的最后一次弹窗证据未完成。
