# R110 切窗音量恢复修复、V8 轻声保护与「智能音效」单开关收口发布

版本 `3.1.0-car.7-r110` / versionCode `82`。

- 代码提交：`459d6b57e730865a4d7f82e6a6d6593f4df25c26`（直接提交至 `main`）。
- 最终发布包 SHA：`d739143e26b2c8aa2ca29c6d4fed6e6efd8f12ed163cbc4170f0aa3ea506ecda`（64,877,430 字节，签名证书 `2feb63c5…` 未更换）。

## 背景（2026-12-08 B01 实车 r109 复盘）

- r109 在 B01 实车（`18:13–18:56`，87 批日志 / 61 段录音含补传 12-07 积压 25 段）确认：录音按日索引 404 修复与车速 `STATIC_STUB`（6 秒自动停轮询）均 100% 生效；Phase 2 舱内 50–250 Hz 路噪感知曲线（驻车 `-77` / 市区 `-60` / 高速 `-51 dBFS`）零反馈无震荡。
- 实车反馈与音频/日志交叉核验发现两项问题，本版一并修复并完成音效档位收口：
  1. **切到其他窗口再切回，音量永久变小**：`18:52:28 → 18:53:16` 切窗往返后，App 内部 PCM `outPeak` 未降（`-5.4 dB`），但扬声器实际传输增益（`mic - play`）骤降 `-4.4 dB` 且持续 60 秒不恢复；根因为 `resumePlay()` 先启旧 `AudioTrack` 后申请焦点、使用已废弃 3 参 `STREAM_MUSIC` 焦点接口（不带 `MEDIA/MOVIE` 属性）、`CarEnhance.applyAudio()` 缓存短路以及跨后台复用旧 `AudioTrack`。
  2. **轻声/耳语仍被放得过大、显吵丢细节**：`12-08` 1,948 条 V8 样本显示极轻/耳语段反而吃到全场最高增益（中位数 `3.33–3.36x`，p90 `4.29–4.74x`，max `5.69x`），同时 `-19.0 dBFS` 叠加 Phase 2 导致强声块 34.5% 撞 `-1.5 dBFS` 限幅天花板。

## 变更

- **切窗/后台音量恢复加固（`AudioFocusHelper.java`、`VideoView.java`、`ExoPlayer.java`、`MyVideoView.java`、`PlayFragment.java`）**：
  - `startInPlaybackState()` 与 `resumePlay()` 改为**先取焦点、再起播**；
  - API 26+ 改用 `AudioFocusRequest.Builder(AUDIOFOCUS_GAIN)` + `AudioAttributes(USAGE_MEDIA, CONTENT_TYPE_MOVIE)` 与 ExoPlayer 对齐，彻底消除旧版 `STREAM_MUSIC` 弃用告警；
  - `restoreVolume()` 改走 `forceApplyVolume()` 穿透 `CarEnhance` 缓存；从后台/失焦恢复播放时在获得焦点后对可寻址 VOD 执行一次轻量同位 `seekTo(currentPosition)`（实车测得仅 ~19 ms）以重建干净 `AudioTrack`，并强制刷新 `ExoPlayer.setVolume`；同时记录系统 `STREAM_MUSIC` 音量格数便于下次实车交叉验证。
- **V8 轻声保护、高净空调优与温和 Phase 2（`CarAudioV8Engine.java`）**：
  - `TARGET_DB` `-19.0 → -20.5 dBFS`（释放 +1.5 dB 净空）；
  - `SPEECH_GATE_DB` `-38.0 → -33.0 dBFS`、`PROG_RELEASE_MS` `8s → 14s`（耳语不再拖低节目基准）；
  - `MAX_PROG_BOOST_DB` `13.5 → 10.5 dB`，中频局部上推 `2.5 → 1.2 dB`（斜率 `0.28 → 0.18`），防叹气拐点提前至 `-6..-11 dB`（耳语/呼吸局部上推归 `0 dB`），三频总上限收至 `10.0 / 11.5 / 10.0 dB`，`MAX_MID_SIDE_LIFT_DB` `1.4 → 1.2 dB`；
  - Phase 2 底噪区间微调为 `-64 ~ -52 dBFS`（12s/15s 慢平滑），高噪满载温和抬升 `TARGET +1.0 dB`（`-20.5 → -19.5 dBFS`）、`M/S +0.5 dB`（`1.2 → 1.7 dB`）、中频上限 `+0.5 dB`。
- **精简音效 UI 为「智能音效」单开关（`CarEnhance.java`、`VodController.java`、`AdvancedSettingsDialog.java`、删除 `AudioModeDialog.java`）**：
  - 退役面向用户的「车载均衡」与「高速压缩」，保留唯一「智能音效」（V8），旧偏好自动迁移至智能音效开；
  - 播放页按钮改为一键直切「智能音效开 / 智能音效关（原始直通）」，高级设置同步收口为「智能音效 · 已开启/已关闭」。

## 验证

- 主机回归 `ALL_HOST_TESTS_PASS`（29 组全绿）：
  - `AudioDynamicsHostTest` **96 checks PASS**（新增耳语-正常对白 `>= 8 dB` 层次保留断言，V8 跨源 `-30/-16 dB -> -20.16 dBFS` `spread=0.00 dB`，温和 Phase 2 驻车 `-20.16` → 高速 `-18.74 dBFS` `+1.42 dB` → 回落 `-20.13 dBFS`）；
  - `AudioFocusHelperHostTest` **80 checks PASS**（覆盖 API 32 `AudioFocusRequest(USAGE_MEDIA/CONTENT_TYPE_MOVIE)` 与 `abandonAudioFocusRequest`）。
- `:app:assemblePythonRelease` 成功，`B01_APK_PASS`（minSdk 32 / arm64-v8a / versionCode 82）。
- MuMu Android 15（`vm0`）实测 `MUMU_R110_VERIFY_PASS`：
  - 安装 SHA 一致（`d739143e…`），`CAR_DISPLAY_PASS`（2880×1620 / d160），冷启动前台无崩溃；
  - 真实 UI 导航进入高级设置，视觉核验仅保留「智能音效 · 已开启」，无「车载均衡 / 高速压缩」残留；
  - 进入内置 20s 诊断片实播：确认 `CarFocus: focus granted synchronously (api=35 attrs=MEDIA/MOVIE)` 且**零** `Use of stream types is deprecated` 警告；实测单键实时切换 `CAR_DIALOGUE_V8` ↔ `ORIGINAL (bypass=true)`（日志与截图双向核验），HOME 切窗往返无崩溃，阿里云实时收到 `r110` 批次，显示已恢复、租约已释放。
- 边界说明：零跑 B01 实车 `CarAudioService` 跨窗切回的硬件扬声器声学电平与新版 V8 轻声主观听感，需下次实车行车日志与录音确认。

## 发布

- R2：[latest.json](https://dl.736.de5.net/tvboxos-car-2880/latest.json) · [历史清单](https://dl.736.de5.net/tvboxos-car-2880/history/3.1.0-car.7-r110.json) · [APK](https://dl.736.de5.net/tvboxos-car-2880/TVBox-Original-Feature-3.1.0-car.7-r110.apk)（整包下载 SHA/签名回读一致）
- GitHub：[v3.1.0-car.7-r110](https://github.com/736368217/tvboxos-car-2880/releases/tag/v3.1.0-car.7-r110)（APK SHA `d739143e…`）
