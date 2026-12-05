# R107 自适应开麦/重采样、车速轮询判别与接收端 4 MiB 上限

版本 `3.1.0-car.7-r107` / versionCode `79`。

- PR #12 已合入 `main`，合并提交 `fbc3f36b30ce7432971c74932ed21438d406a87f`，head `f6a5afbf`。
- 版本提交 `c64bc0f1a7b8054b8ca031d4ecec414bfb010675`。

## 功能与修复

- **舱内录音自适应开麦**：首次开麦与 5 秒自测前调用 `AudioManager.getDevices(GET_DEVICES_INPUTS)`，把车机输入设备的采样率、声道数、`channelMask`/`channelIndexMask` 写入 `cabin_rec_input_dev`。
- `openAudioRecord()` 改为参数探测阶梯：`VOICE_RECOGNITION / MIC / CAMCORDER / UNPROCESSED / DEFAULT` × `16k / 48k / 44.1k` × `MONO / STEREO`，并追加设备上报的索引掩码（兼容 4 麦阵列），命中后缓存复用。
- 新增纯 Java `PcmResampler`：48 kHz/32 kHz 整数抽取（跨块进位）、44.1 kHz 线性插值、多声道均值下混，统一输出 16 kHz 单声道。
- 连续开麦失败改为指数退避 `5s → 15s → 30s → 60s`，自测失败写 `cabin_rec_selftest_failed`。
- **车速 10 Hz + 兜底轮询**：注册频率调到 `10.0f`（按 `CarPropertyConfig` 范围钳位），初值记录 `status/val/timestampNs`（`vehicle_speed_seed`）；回调静默超过 5 秒后每 2 秒 `getProperty`，数值或时间戳变化即恢复实时值，长期静止则每 30 秒 `vehicle_speed_poll_static` 并在 UI 显示「静态值 raw=… (无更新)」。
- **阿里云接收端**：`server.py` 的 `MAX_BYTES` 改为读取 `DIAG_MAX_BYTES`（默认 4 MiB），nginx `client_max_body_size` 8m，env 示例同步。

## 验证

- 主机回归 `ALL_HOST_TESTS_PASS`；`PcmResamplerHostTest` 338 项、`CabinNoiseEstimatorHostTest` 58 项通过；`python3 -m py_compile` 与 `DIAG_MAX_BYTES=4194304` 加载校验通过。新测试文件由 `car/ci/run-host-tests.py` 自动发现并执行。
- `:app:assemblePythonRelease` 成功；`B01_APK_PASS`（minSdk 32 / arm64-v8a）。
- 最终包 64,873,334 字节，SHA-256 `012864b35eef68a7d1f7dedde778b5372c549b84abaa33896c2d5aaf151a02d5`，签名证书 `2feb63c5…`（未换）。
- vm1（MuMu Android 15）：安装 SHA 与候选一致，versionCode 79，`CAR_DISPLAY_PASS`，冷启动 `HomeActivity` 前台、crash buffer 空。
- 阿里云已收到 r107 批次：`latest.json` 的 `appVersion=3.1.0-car.7-r107`，`latestUrl` 指向 `http://47.98.97.102/...`。
- 服务端配置已同步到阿里云并重启：service active、`DIAG_MAX_BYTES=4194304`、nginx reload 成功；公网 3 MiB 上传 200 且回读字节数一致，5 MiB 返回 413，错令牌 403。
- 收尾：机主 R104 包按备份还原（`bd237652…`、versionCode 76），显示复位，vm1 租约已释放。

## 边界与遗留

- PR 中的 145 次开麦失败来自 B01 高通 Audio HAL，MuMu 无法复现该 HAL 行为；自适应探测与重采样的最终有效性必须靠晚上实车日志验证。
- 车速静默轮询同理：MuMu 没有 `android.car`，只能验证功能链路与构建，真实 VHAL 静态值判别要看实车 `vehicle_speed_*` 事件。
- 云端接收上限是单请求 4 MiB；日志/录音累积是否仍会撞限要看实车观察。
- 服务端 `server.py` 与 nginx 配置已同步，下次固定同一台阿里云机器即可；如换机需按 `car/handover/aliyun-diag/` 重新部署。

## 发布

- R2：[latest.json](https://dl.736.de5.net/tvboxos-car-2880/latest.json) · [历史清单](https://dl.736.de5.net/tvboxos-car-2880/history/3.1.0-car.7-r107.json) · [APK](https://dl.736.de5.net/tvboxos-car-2880/TVBox-Original-Feature-3.1.0-car.7-r107.apk)
- GitHub：[v3.1.0-car.7-r107](https://github.com/736368217/tvboxos-car-2880/releases/tag/v3.1.0-car.7-r107)
- 诊断日志主通道：`http://47.98.97.102/logs/tvboxos-car-2880/latest.json`
