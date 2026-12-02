# R103 音频引擎 V8（「智能人声」）架构与校准说明

> **适用版本**：`3.1.0-car.7-r103+`（作为独立可选模式 `Mode.CAR_DIALOGUE_V8` / 「智能人声」与 v7「车载均衡」「高速压缩」并存，方便实车随时 A/B 切换）  
> **核心代码**：
> - `player/src/main/java/xyz/doikki/videoplayer/exo/CarAudioV8Engine.java`
> - `player/src/main/java/xyz/doikki/videoplayer/exo/CarAudioDynamicsEngine.java`
> - `app/src/main/java/com/github/tvbox/osc/ui/dialog/AudioModeDialog.java`
> - `car/tests/AudioDynamicsHostTest.java`

---

## 1. 为什么需要 V8（从 v4 → v7 的物理瓶颈复盘）

在 B01 车机实车路测（`标准录音 9–12`）与三部真实番剧原片（《乱马 1/2》`-32.2 dBFS`、《穹顶》`-28.4 dBFS`、《暗部少女》`-24.4 dBFS`）的迭代中，单频段 0-lookahead 宽带压缩暴露出 4 个架构级天花板：

1. **全混音 RMS 无法区分人声与 BGM/爆炸**：遇到高响度摇滚 OP 或爆炸声，宽带程序跟踪器会被误拉高，反而压低后续正常对白（跨片源离散度仍达 `3.8 dB`）。
2. **低频劫持人声**：番剧/电影低频鼓点能量最大，宽带整体拉高时低频最先撞上 `-1.5 dBFS` 峰值限幅器，触发全频压限，把同时说话的女声一起压糊。
3. **0 ms 前瞻逐样本硬限幅**：突发喊叫或瞬态撞墙瞬间直接砍增益，易产生泵感与「放大又被缩回」的主观听感。
4. **未利用立体声中置人声结构**：影视/番剧立体声中 90%+ 对白集中在声场正中 `Mid = (L+R)/2`，而 BGM/混响分布在 `Side = (L-R)/2`；宽带同时放大 `Mid` 与 `Side` 等于把伴奏一起拉吵。

因此 V8 放弃「按片源写特判」的打地鼠路线，改用**一套声学完备的统一实时架构**，综合了广播与实时通信领域的 4 项成熟标准：
- **ITU-R BS.1770 / EBU R128**（K-weighting 心理声学响度计量）
- **Dolby Dialogue Intelligence / Netflix / ATSC A/85**（对白门控响度 Dialog-Gated Loudness）
- **Android `DynamicsProcessing` / 专业广播多频段压缩（MBC）**（低/中/高频独立分频压缩）
- **FFmpeg `dynaudnorm` / 专业母带限幅**（前瞻滑动窗口透明峰值限幅）

---

## 2. V8 信号链路与算法设计

```text
Input PCM (1..8ch, 8..96 kHz, 10 ms block)
  │
  ├──► [Sidechain] ITU-R BS.1770 K-Weighting (2-stage biquad: +4 dB high-shelf + 38 Hz RLB HPF)
  │       └─► Dialog Gate: kDb > -42 dBFS & vocalRatio(250-3500Hz) > 0.35 & stereo centerRatio > 0.55
  │              └─► Program Leveler: target -18.0 dBFS, boost [-6, +17.5 dB], 3s bootstrap → 18s attack / 5s release
  │                  (纯音乐/无对白超过 15 s 后启用 12 s 慢速兜底跟踪，保证纯音乐也能平滑对齐)
  │
  ├──► [3-Band LR2 Crossover] 2nd-order Linkwitz-Riley (250 Hz / 3500 Hz), 相位对齐平坦叠加 LP + (-HP)
  │       ├─► Low  (< 250 Hz)     : 独立低频峰值控制 (thr -17.5 dBFS, slope 0.55, max -7 dB)，绝不压低人声
  │       ├─► Mid  (250-3500 Hz)  : ±2 dB 透明死区 + 温和托举 (+3.5 dB) + 防叹气衰减 (target-12 dB 以下回落)
  │       │                         + 立体声 Mid/Side 中置人声微托举 (最高 +1.8 dB × speechProb)
  │       └─► High (> 3500 Hz)    : 温和齿音保护 (thr -18.5 dBFS, slope 0.35, max -4 dB)，保持女声通透不刺耳
  │
  └──► [Recombine] Low + Mid + High
          └─► [15 ms Lookahead Peak Limiter] O(1) 单调队列滑动最大峰值 + 5 ms 平滑压限 / 80 ms 释放
                 └─► 严格锁定 -1.5 dBFS (0.841395) B01 硬件无损天花板
```

### 关键工程约束（车机实时安全）
- **零音频线程堆分配**：所有 biquad 状态、3 频段临时缓冲、15 ms 环形缓冲与单调队列数组均在采样率/声道数变化时一次性分配，渲染线程内 0 GC。
- **O(1) 摊还复杂度前瞻窗口**：15 ms（48 kHz 下 720 帧）滑动最大峰值采用定长循环单调队列维护，每样本仅需约 2 次比较，避免 720 次线性扫描；8295 车机实测 CPU 开销极低。
- **延迟预算**：固定 `15 ms` 前瞻延迟，远低于人眼音画同步感知阈值（~45 ms）；切集、拖动进度条、切换模式时 `reset()` 立即清空环形缓冲与滤波器状态，无残音。
- **多采样率/多声道兼容**：K-weighting 与 LR2 分频器均通过双线性变换按实时采样率动态生成系数，已通过 `44.1 kHz 1ch`、`48 kHz 2ch`、`96 kHz 8ch` 宿主机单测。

---

## 3. 三部真实原片仿真对比（每部截取 6 分钟完整对白/场景）

| 片源（原片中位响度） | `r102` v6 车载均衡 | `r103` v7 车载均衡 | **`r103` v8 智能人声** |
|---|---|---|---|
| **《乱马 1/2》** (`-32.2 dBFS`) | `-23.56 dBFS` · Crest `17.4` | `-18.66 dBFS` · Crest `16.7` | **`-17.99 dBFS`** · Crest `16.1` · 语音检出 `62.9%` |
| **《穹顶》** (`-28.4 dBFS`) | `-23.86 dBFS` · Crest `19.1` | `-18.95 dBFS` · Crest `17.5` | **`-18.41 dBFS`** · Crest `16.7` · 语音检出 `62.3%` |
| **《暗部少女》** (`-24.4 dBFS`) | `-20.02 dBFS` · Crest `15.9` | `-15.09 dBFS` · Crest `13.6` | **`-17.08 dBFS`** · Crest `15.1` · 语音检出 `57.8%` |
| **三部跨片源离散度** | `3.84 dB` | `3.86 dB` | **`1.33 dB`（收敛近 3 倍）** |

- **宿主机单测（`AudioDynamicsHostTest`，84 项检查全部通过）**：
  - `-30 dBFS` 与 `-16 dBFS` 人声跨片源对齐：`spread = 0.00 dB`（均稳定在 `-17.12 dBFS`）。
  - **80 Hz 低频爆发抗干扰测试**：连续注入 2 秒高能量 80 Hz 低频爆炸后，对白基准仅漂移 `0.01 dB`（`-17.12 → -17.13 dBFS`），彻底杜绝低频压低人声。
  - **500% 极端瞬态测试**：`48kHz/2ch`、`44.1kHz/1ch`、`96kHz/8ch` 均严格锁死在 `0.8414`（`-1.5 dBFS`）以内。

---

## 4. 实车 A/B 验收指引

1. 在播放页点击音频模式按钮（或进入 **设置 → 高级设置 → 增强音量**），可见 4 个可选档位：`原始声音` / `车载均衡` / `高速压缩` / **`智能人声`**。
2. 保持 App 内音量为 `100%`，车机硬件 EQ 维持 `音效aaaa` 与日常听音乐相同的媒体音量格数。
3. 依次在《乱马 1/2》（低电平老番）、《暗部少女》（高电平新番）与强低频打斗片段之间切换 `车载均衡 (v7)` 与 `智能人声 (v8)`，重点对比：
   - 跨片源切换时是否几乎不用拧音量；
   - 高速路噪下女声与辅音是否更靠前、更清晰；
   - 爆炸/OP 后回到轻声对白时，是否不再出现「声音突然被缩回」或发糊现象。
