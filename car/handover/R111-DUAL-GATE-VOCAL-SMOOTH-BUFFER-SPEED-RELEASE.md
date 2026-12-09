# R111 双门限轻声清晰度 V8、流畅优先缓冲与真实下载速率计发布

版本 `3.1.0-car.7-r111` / versionCode `83`。

- 代码提交：`504d91b94b3f96d83d947bc42363d443860b3b9d`（直接提交至 `main`）。
- 最终发布包 SHA：`a239a8b2586eb6fc29f9ff8190e90947f0da2a41618e96d1f0b9a80abfec95af`（64,877,430 字节，签名证书 `2feb63c5…` 未更换）。

## 背景（2026-12-09 实车反馈 + 原片 `playlist (1).mp4` 离线复盘）

1. **轻声句子仍偏小难听清**：对桌面 23 分 43 秒原片（48 kHz 立体声）全片跑离线 `r110` 基准发现，全片 36% 片段位于 `-40..-28 dBFS`，`r110` 过度收紧中频局部上推（`+1.2 dB`）且 `-33 dBFS` 单门限把 `-35..-29 dBFS` 真实轻声对白排除在语音检测外，导致这些句子输出落到 `-25..-32 dBFS`（比正常对白低 9–15 dB），在行车路噪下容易听不清。
2. **右上角网速虚高（显示 2.5 MB/s 却卡顿）**：`PlayerUtils.getNetSpeed()` 实际调用的是全系统 `TrafficStats.getTotalRxBytes()`（汇总全车机所有 App + CarClash VPN/本地代理多网卡重复计数），且静态时间戳无锁竞争，导致媒体流停滞时仍显示虚假高网速。
3. **频繁缓冲卡顿（12-09 单程卡顿 8 次，最长 18.1 秒）**：`r103` 拉高的 `min=90s / max=240s / 160 MiB` 激进预载持续猛拉 HLS 源站易触限流，叠加继承自 `OkGo` 的 `20s` 读超时与仅 `3s` 的卡顿后恢复缓冲，引发连续二次卡顿（`18:33` 53 秒内连卡 4 次）。

## 变更

- **双门限居中轻声清晰度引擎（`CarAudioV8Engine.java`）**：
  - 慢节目门限保持 `-32 dBFS`（轻声绝不拉低整集基准）；新增 `-39 dBFS` 轻声对白检测（要求 `vocalRatio > 0.42` 且 `centerRatio > 0.62`），仅对 250–3500 Hz 居中轻声人声给 `+4.0 dB`（高速 `+4.8 dB`）语音门控上推与 `1.5 → 2.2 dB` 中置浮出；气声/风噪/宽立体声环境音自动衰减至 15% 上推与 `0 dB` 中置提拉；低频与高频总上限维持 `10.0 dB` 不变。
  - 原片全片离线实测：典型轻声句（如 `02:42.5` `-33 dB` 耳语）比 `r110` 清晰抬升 `+3.0 ~ +3.3 dB`，而风噪/环境段与 `<-40 dB` 气声中位数基本不变，平均波峰因数保持 `11.6 dB`、驻车限幅率仅 `2.31%`。
- **真实 ExoPlayer 媒体下载速率计（`ExoTransferSpeedTracker.java`、`ExoMediaSourceHelper.java`、`ExoMediaPlayer.java`、`PlayerUtils.java`）**：
  - 将 2 秒滑动窗 `TransferListener` 直挂 `OkHttpDataSource.Factory`，`getTcpSpeed()` 仅统计 ExoPlayer 实际收到的网络媒体字节，停流 ≥ 2 秒自动归零；同时修正 `PlayerUtils.getNetSpeed()` 改用 `getUidRxBytes()` 并加锁防首调尖峰。
- **流畅优先缓冲与快失连接重试（`ExoPlayer.java`、`OkGoHelper.java`）**：
  - `DefaultLoadControl` 调整为 `min=25s / max=60s / cap=48 MiB / back=15s`，起播 `1.5s`、卡顿后安全垫提高到 `4.5s` 且 `prioritizeTimeOverSizeThresholds=true`；
  - ExoPlayer 专属 `ItvClient` 设置 `connectTimeout=8s / readTimeout=10s / writeTimeout=10s`，配合 `HlsErrorHandlingPolicy` 500 ms 快速切新连接重试；卡顿超时从 `15s` 收至 `10s`（仅当缓冲推进 ≥ 2s 才重置计时），并在卡顿日志打印实时 `bufferedAheadMs` 与 `exoSpeedKBps`。

## 验证

- 主机回归 `ALL_HOST_TESTS_PASS`（30 组全绿）：
  - `AudioDynamicsHostTest` **97 checks PASS**（新增双门限居中轻声 vs 宽立体声环境音区分断言，V8 跨源 `-30/-16 dB -> -19.39 dBFS` `spread=0.00 dB`，高速自适应 `+1.59 dB`）；
  - 新增 `ExoTransferSpeedTrackerHostTest` **6 checks PASS**（稳态 1 MiB/s 精度、停流 2s 归零、非网络缓存忽略、环绕覆盖）。
- `:app:assemblePythonRelease` 成功，`B01_APK_PASS`（minSdk 32 / arm64-v8a / versionCode 83）。
- MuMu Android 15（`vm0`）实测 `MUMU_R111_VERIFY_PASS`：安装 SHA 一致（`a239a8b2…`），`CAR_DISPLAY_PASS`（2880×1620 / d160），确认日志 `echo-exo-car-prebuffer-load-control min=25s max=60s cap=48MB rebuf=4.5s back=15s`、现代焦点协议 `api=35 attrs=MEDIA/MOVIE` 零弃用告警、高级设置单行「智能音效」、诊断片 V8 ↔ 原始声音直通切换与 HOME 切窗无崩溃；显示已恢复、租约已释放。
- 边界说明：实车蜂窝弱网下流畅度改善幅度、右上角真实速率读数及新版双门限轻声听感，需下次 B01 实车行车验证。

## 发布

- R2：[latest.json](https://dl.736.de5.net/tvboxos-car-2880/latest.json) · [历史清单](https://dl.736.de5.net/tvboxos-car-2880/history/3.1.0-car.7-r111.json) · [APK](https://dl.736.de5.net/tvboxos-car-2880/TVBox-Original-Feature-3.1.0-car.7-r111.apk)（整包下载 SHA/签名回读一致）
- GitHub：[v3.1.0-car.7-r111](https://github.com/736368217/tvboxos-car-2880/releases/tag/v3.1.0-car.7-r111)（APK SHA `a239a8b2…`）
