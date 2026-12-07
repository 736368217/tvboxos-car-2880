# R109 录音日索引修复、车速静态占位修复与 Phase 2 底噪自适应 V8 发布

版本 `3.1.0-car.7-r109` / versionCode `81`。

- 代码提交：`b9903b448446143b32885dac8de8d0d53fa64e8c`（直接提交至 `main`）。
- 最终发布包 SHA：`b27821b350b817ef723c1e77d4597b7a612c6e5a45cfcda040f1c7be5ce0c149`（64,873,334 字节，签名证书 `2feb63c5…` 未更换）。

## 背景（2026-12-07 B01 实车 r108 首测复盘）

- r108 在 B01 实车（`tvbox-5fbd191b-8c1d-4c06-986a-baa0f690f2c8`，`18:41–19:08`）连续上传 55 批日志零失败，命中 `MIC@48k/2ch(m0xc)` + 软编码器 `c2.android.aac.encoder`，无误让行（`cabin_rec_other_sessions sid=137/src=14`，`silencedEvents=0, yieldEvents=0`），无缝录完 26 段 60s `.m4a`；首段录音实听与频谱确认 B01 内置麦**无明显硬件 AEC**，且 50–250 Hz `floor` 完整分辨驻车（`-71.2 ~ -67.1 dBFS`）、市区（`-65 ~ -59 dBFS`）与高架中高速（`-58.2 ~ -54.4 dBFS`）。
- 同次实车日志暴露两处问题并在本版修复：
  1. `DiagLog.getDiagObjectText()` 对当前主通道 404 未返回空串 `""`，导致每天首段录音写 `audio_dates/YYYY-MM-DD.json` 恒返回 `date=false`、本地缓存队头阻塞并连刷 77 次 `cabin_audio_index_pending`；
  2. B01 在 `CarPropertyManager.registerCallback()` 时立刻推送初始粘性回调（`raw=10.0@ts=0`、`disp=0.0@ts=0`），`VehicleSpeedMonitor.handlePropertyValue()` 无条件写入 `lastCallbackMs` 导致 `STATIC_STUB` 无法触发（连刷 61 次 `vehicle_speed_poll_static cbUpdates=4`）。

## 变更

- **录音按日索引 404 修复（`DiagLog.java`、`CabinAudioRecorder.java`）**：`getDiagObjectText()` 改为直查当前生效通道 `activeBase`，HTTP 200 返回正文、HTTP 404 返回空串 `""`（触发 `mergeAudioDateIndex()` 新建当日索引）、网络/服务端异常重试后返回 `null` 防止覆盖；`AacSliceWriter.releaseQuietly()` 补齐 `muxerStarted = false` 防御复位。升级后车机本地积压的 26 段录音会自动补齐索引并清理。
- **车速静态占位修复（`VehicleSpeedMonitor.java`）**：新增 `isLiveSpeedUpdate(timestampNs, previousValue, newValue)`，仅在 `timestampNs > 0` 或数值变化 `>= 0.05` 时才记为有效回调并进入 `ACTIVE`；B01 初始粘性 `ts=0` 回调不再阻断 `STATIC_STUB` 收口与后台 2 秒轮询退出。
- **Phase 2 舱内底噪自适应智能人声（`CarAudioV8Engine.java`、`CarAudioDynamicsEngine.java`、`AudioGainProcessor.java`、`CabinAudioRecorder.java`）**：
  - 将零反馈 50–250 Hz 路噪底噪经无锁 `AudioGainProcessor.updateCabinNoiseFloorDb()` 传入 V8（45 秒超时自动失效，录音停录/静音立即清空）。
  - 按 B01 实车底噪曲线标定：`<= -66 dBFS`（驻车/停等）`adapt = 0.0`（与 r108 完全一致），`-66 → -54 dBFS` 线性映射至 `0.0 → 1.0`，以 **12 秒上升 / 15 秒回落** 慢时间常数平滑过渡。
  - 满载高噪时温和抬升 `TARGET_DB`（`-19.0 → -17.5 dBFS`）、`MAX_MID_SIDE_LIFT_DB`（`1.4 → 2.0 dB`）与中频人声上限（`14.5 → 15.5 dB`），低频（`12.5 dB`）与高频（`13.0 dB`）上限保持不变，继续严守 `-1.5 dBFS` 前瞻限幅峰顶；`CarAudioGain` 日志同步打印 `adapt=` 与 `floor=` 便于实车核验。

## 验证

- 主机回归 `ALL_HOST_TESTS_PASS`（29 组全绿），`AudioDynamicsHostTest` 增至 **95 checks PASS**（含 Phase 2 驻车 0 偏移、12s 缓升、高速 `+1.99 dB` 居中人声抬升、500% 冲击峰顶保护、15s 静默回落回归）。
- `:app:assemblePythonRelease` 成功，`B01_APK_PASS`（minSdk 32 / arm64-v8a / versionCode 81）。
- MuMu Android 15（`vm0`）设备代理验收：安装 SHA 与构建包一致（`b27821b3…`），`CAR_DISPLAY_PASS`（2880×1620 / d160 / 无 override），冷启动 `HomeActivity` 前台（1598 ms）、crash buffer 空，2880×1620 首页截图渲染完整，阿里云实时收到 `r109` 诊断日志批次且 R2 更新通道探测成功；显示已恢复、租约已释放。注：MuMu 无法模拟 B01 真车 VHAL 粘性 `ts=0` 回调、车机本地积压 26 段录音补传及真实行车路噪自适应听感，均待下次实车复核。

## 发布

- R2：[latest.json](https://dl.736.de5.net/tvboxos-car-2880/latest.json) · [历史清单](https://dl.736.de5.net/tvboxos-car-2880/history/3.1.0-car.7-r109.json) · [APK](https://dl.736.de5.net/tvboxos-car-2880/TVBox-Original-Feature-3.1.0-car.7-r109.apk)（整包下载 SHA/签名回读一致）
- GitHub：[v3.1.0-car.7-r109](https://github.com/736368217/tvboxos-car-2880/releases/tag/v3.1.0-car.7-r109)（APK SHA `b27821b3…`）
