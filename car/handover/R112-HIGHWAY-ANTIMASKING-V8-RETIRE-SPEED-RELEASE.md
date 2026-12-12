# R112 高速抗路噪去掩蔽 V8、敏捷底噪窗与车速设置项清理发布

版本 `3.1.0-car.7-r112` / versionCode `84`。

- 代码提交：`e31939f565988da7abdc2fc8fa9bf5ca695867e8`（直接提交至 `main`）。
- 最终发布包 SHA：`3f8d8ab4dea927e5ebbba4d5f415379bf89a098b03bdec55e4a8666cff06207a`（64,865,142 字节，签名证书 `2feb63c5…` 未更换）。

## 背景（2026-12-10 / 12-11 两日实车复盘）

- 12-11 全程 34 段实车录音与 1,860 条 `CarAudioGain` 交叉审计确认：
  1. `CabinNoiseEstimator` 路噪检测准确（高噪段误差仅 `0.2–2.7 dB`，0 段漏检），但 200 槽 15 百分位窗在刚上高架/高速的头 20–40 秒存在 `6–8 dB` 滞后；
  2. 高速下车厢真实底噪较驻车在 `50–250 Hz` 暴涨 `+18.8 dB`、`250–1000 Hz` 暴涨 `+15.3 dB`、`1k–3.5k Hz` 暴涨 `+14.1 dB`，而 `r111` 满载仅给 `+1.0 dB` 目标抬升且全程限幅率仅 `0.48%`（大量净空未用），导致高速下部分对白仍被胎噪/风噪掩蔽；
  3. 零跑 B01 AOSP VHAL 车速属性已实锤永久静态占位，不再保留失效的设置行与后台探针。

## 变更

- **高速声学去掩蔽增强（`CarAudioV8Engine.java`，驻车 `adapt=0` 零变化）**：
  - 高速目标抬升 `1.0 → 2.4 dB`（`-20.0 → -17.6 dBFS`，等效自动多拧 ~1.2 格音量），中频总上限放宽至 `15.7 dB`，轻声居中上推提至 `+5.2 dB`，中置人声浮出加码至 `1.5 → 2.5 dB`；
  - 新增高速 `<250 Hz` 冗余低频轻切（`0 → -2.5 dB`），将低频峰值净空让渡给人声；
  - 新增高速专属 `2.4 kHz`（`Q = 1.1`）宽 Q 人声明晰度峰值滤波器（驻车 `0 dB` 完全旁路，高速随 `adapt` 平滑抬升至 `+2.2 dB`），针对性补偿 B01 车厢 2–3 kHz 凹陷并穿透胎噪风噪；
  - 上升时间常数由 `12s` 缩至 `8s`（回落维持 `15s`）。
- **敏捷底噪采样窗（`CabinNoiseEstimator.java`）**：
  - `WINDOW_SLOTS` 由 `200` 缩至 `80`（~1.6s 安静间隙）、百分位改为 `20%`，消除刚上高架/高速时的滞后。
- **清理失效车速项（`AdvancedSettingsDialog.java`、`CabinAudioRecorder.java`、`DiagLog.java`、删除 `VehicleSpeedMonitor.java`）**：
  - 移除高级设置中的「车速/车况检测」行及诊断复制里的 `speed=` 字段，退役并删除 `VehicleSpeedMonitor.java`。

## 验证

- 主机回归 `ALL_HOST_TESTS_PASS`（30 组全绿）：
  - `AudioDynamicsHostTest` **98 checks PASS**（驻车 `-19.39` → 高速 `-15.83 dBFS` `+3.56 dB`，2.4 kHz 清晰度相对 1 kHz 净高 `+1.05 dB`，500% 冲击峰顶严守 `-1.5 dBFS`）；
  - `CabinNoiseEstimatorHostTest` **59 checks PASS**（新增高速爬坡响应断言：`ramp=-69.7 → -51.6 dBFS`）。
- 原片 `playlist (1).mp4` 23 分 43 秒离线对照与直接试听：高速段轻声对白清晰浮出且平均波峰因数保持 `11.8 dB`，无发刺破音。
- `:app:assemblePythonRelease` 成功，`B01_APK_PASS`（minSdk 32 / arm64-v8a / versionCode 84）。
- MuMu Android 15（`vm0`）实测 `MUMU_R112_VERIFY_PASS`：安装 SHA 一致（`3f8d8ab4…`），`CAR_DISPLAY_PASS`（2880×1620 / d160），高级设置确认仅保留「智能音效」且无「车速」行残留，诊断片 V8 ↔ 原始声音直通切换与现代焦点协议无崩溃；显示已恢复、租约已释放。
- 边界说明：真实 B01 高速 100–120 km/h 下的 2.4 kHz 去掩蔽主观听感与 80 槽底噪爬坡速度，需下次实车行车复核。

## 发布

- R2：[latest.json](https://dl.736.de5.net/tvboxos-car-2880/latest.json) · [历史清单](https://dl.736.de5.net/tvboxos-car-2880/history/3.1.0-car.7-r112.json) · [APK](https://dl.736.de5.net/tvboxos-car-2880/TVBox-Original-Feature-3.1.0-car.7-r112.apk)
- GitHub：[v3.1.0-car.7-r112](https://github.com/736368217/tvboxos-car-2880/releases/tag/v3.1.0-car.7-r112)（APK SHA `3f8d8ab4…`）
