# R104 车速探测（U1）与播放期诊断录音上云（U2）一期实施文档

> **参考边界**：`53-recording-and-vehicle-condition-development-guide.md`（不修改系统权限、不绕过用户授权、默认不录音、不写入任何车控信号）
> **一期定位**：先完成「只读车速探针 + 显式授权播放录音上云 + 零回声车内底噪观测」并实车验证 U1/U2，**本阶段暂不自动介入音频引擎增益**，确保零风险。

---

## 1. 核心模块与代码位置

| 模块 | 文件 | 职责 |
|---|---|---|
| **车速/车况探针（U1）** | `app/src/main/java/com/github/tvbox/osc/diag/VehicleSpeedMonitor.java` | 反射接入 `android.car.CarPropertyManager`，5 Hz 只读订阅 `PERF_VEHICLE_SPEED` (`291504647`)、`PERF_VEHICLE_SPEED_DISPLAY` (`291504648`) 与可选 `CURRENT_GEAR` (`289408001`)；严格区分无权限/不支持/过期与有效 `0.0`。 |
| **零回声底噪估计器** | `app/src/main/java/com/github/tvbox/osc/diag/CabinNoiseEstimator.java` | 对 16 kHz 单声道麦克风 PCM 做 `50–250 Hz` 胎噪/风噪带通滤波，**仅在 `AudioGainProcessor.latestOutputRmsDb() < -42 dBFS`（句间静默窗口）采样**并取第 15 百分位最小统计，彻底消除车机自播放声学正反馈。 |
| **播放期录音与上云（U2）** | `app/src/main/java/com/github/tvbox/osc/diag/CabinAudioRecorder.java` | 默认关闭；显式开启并授予 `RECORD_AUDIO` 后，在播放状态自动以 `VOICE_RECOGNITION`（回退 `DEFAULT`）采集，绝不申请 `AudioFocus`；监听 `AudioRecordingCallback` 与 `isClientSilenced()`，遇到车载 AI ASR/电话/BT SCO 立即让行释放（`SUSPENDED_FOR_AI`），结束后冷却 5 秒恢复；硬件 `MediaCodec` 编码为 `16 kHz / 32 kbps` AAC-LC（60 秒约 `240 KiB`，严格 `< 420 KiB`）分片上传 R2。 |
| **入口与可见指示** | `AdvancedSettingsDialog.java` / `PlayFragment.java` / `VodController.java` | 高级设置新增「行车诊断录音上云」开关与「车速/车况检测」状态行；录音活跃时播放页右上角状态徽标显示 `● 录音中`。 |

---

## 2. R2 线上录音读取接口（AI 直接分析用）

复用现有 `dl.736.de5.net` R2 公开读通道（无需令牌，查询追加 `?ts=<ms>` 防缓存）：

| 用途 | URL | 说明 |
|---|---|---|
| **最新一段实车录音元数据** | `https://dl.736.de5.net/logs/tvboxos-car-2880/audio_latest.json` | 含 `audioUrl`、时长、字节数、当前音频档位、App 音量、原始车速 `speedRaw`、车速状态 `speedState`、句间底噪 `cabinNoiseFloorDb`、让行/静音次数；不写入剧名等不必要敏感元数据 |
| **当天全部录音分片清单** | `https://dl.736.de5.net/logs/tvboxos-car-2880/audio_dates/YYYY-MM-DD.json` | 当日所有 60 秒 `.m4a` 分片列表 |
| **原始 `.m4a` 音频对象** | `https://dl.736.de5.net/logs/tvboxos-car-2880/audio/<device>-<ts>.m4a` | `16 kHz` 单声道 `32 kbps` AAC-LC（单段约 240 KiB，本地离线缓存上限 32 MiB（约 130 分钟），每日上传上限 240 段（4 小时）） |

---

## 3. 实车验收清单（U1 + U2）

1. **U1 车速验证**：
   - 进入 **设置 → 高级设置 → 车速/车况检测**，若显示「无权限（点此授权）」，点击授予 `CAR_SPEED`（如系统弹窗未弹出，可在 User 10 通过 `pm grant <pkg> android.car.permission.CAR_SPEED` 授权）。
   - 行车观察状态值与仪表盘对比，并在 R2 诊断日志中核对 `vehicle_speed_cfg` 与 `vehicle_speed raw=... disp=...` 确认真实单位（`m/s` 还是 `km/h`）。
2. **U2 录音与 AI 唤醒并发验证**：
   - 进入 **设置 → 高级设置 → 行车诊断录音上云** 开启并授予 `RECORD_AUDIO`。
   - 播放番剧确认右上角出现 `● 录音中`，行驶 2–5 分钟后检查 `audio_latest.json` 是否收到 `.m4a` 分片及 `cabinNoiseFloorDb` 底噪数据。
   - **关键测试**：在录音运行中多次唤醒车载语音（小零），观察唤醒成功率、是否触发 `cabin_rec_yield` 让行日志、语音结束后 5 秒是否平稳恢复。

---

## 4. 二期演进预告（U1/U2 实车确认后）

拿到一期实车车速单位、`cabinNoiseFloorDb` 分布曲线与 AI 并发结论后，二期将把车速先验与 `cabinNoiseFloorDb` 融合为平滑连续指数 `cabinNoiseIndex ∈ [0.0, 1.0]`，直接接入 `CarAudioV8Engine` 连续动态调节目标对白响度（`-19.5 → -17.0 dBFS`）与中置人声托举（`+0.8 → +2.2 dB`）。
