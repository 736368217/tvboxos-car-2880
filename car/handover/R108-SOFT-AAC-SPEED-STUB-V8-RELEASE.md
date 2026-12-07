# R108 软 AAC/录音让行、车速静态收口与 V8 防泵浦发布

版本 `3.1.0-car.7-r108` / versionCode `80`。

- PR #13 已合入 `main`，合并提交 `a1e77b12837de0f9c77d1cc7fbdd72293805c34d`。
- 合入后补修提交 `935ec1c60d2fb1470b6cab9d4d7565e6de38368`：AAC 候选必须完成 `configure/start` 才算命中，失败继续下一候选；车速静态收口只接受有效属性值，避免把状态/权限错误误判为静态占位。
- R108 版本提交 `3d3a948f88739dde63448bdf44790a2ed25fc52c`；最终发布包 SHA 为 `69c2d88bf4eaa58b381a7a565c451a37047b9062b05f216db024528f3dc63175`。

## 变更

- 录音 AAC 优先选择 `c2.android.aac.encoder` / `OMX.google.aac.encoder`；每个候选都完成配置和启动检查，失败释放后继续尝试，最后才回落 MIME 自动选择。
- B01 常驻后台语音会话不再因为“存在非本会话录音”而主动让行；只对 `VOICE_COMMUNICATION / VOICE_CALL / VOICE_UPLINK / VOICE_DOWNLINK` 或系统明确静音让行，并记录后台会话来源。
- 车速 VHAL：10 Hz 注册与轮询保留；只有属性状态可用、值有效、时间戳为 0 且连续三次无回调才收口 `STATIC_STUB`，异常/无权限不误报静态值。
- V8：降低极轻对白最大程序增益，延长释放与门限保持，加入门限重开平滑，降低低码率 HE-AAC 耳语过推与泵浦。

## 验证

- 主机回归 `ALL_HOST_TESTS_PASS`，`AudioDynamicsHostTest`、`PcmResamplerHostTest`、`CabinNoiseEstimatorHostTest` 均通过。
- `:app:assemblePythonRelease` 成功，`B01_APK_PASS`（minSdk 32 / arm64-v8a）。
- 最终签名包 64,873,334 字节，SHA-256 `69c2d88bf4eaa58b381a7a565c451a37047b9062b05f216db024528f3dc63175`，签名证书 `2feb63c5…`（未换）。
- PR #13 设备代理验收：最终 R108 安装 SHA 与候选一致，versionCode 80，`CAR_DISPLAY_PASS`，冷启动前台、crash buffer 空。MuMu 无 `android.car`/B01 Qualcomm Audio HAL，真实 VHAL 静态判别与硬编崩溃仍需实车复核。
- 设备和租约收尾：机主 R104 包还原、显示复位、vm1 租约释放。

## 发布

- R2：[latest.json](https://dl.736.de5.net/tvboxos-car-2880/latest.json) · [历史清单](https://dl.736.de5.net/tvboxos-car-2880/history/3.1.0-car.7-r108.json) · [APK](https://dl.736.de5.net/tvboxos-car-2880/TVBox-Original-Feature-3.1.0-car.7-r108.apk)
- GitHub：[v3.1.0-car.7-r108](https://github.com/736368217/tvboxos-car-2880/releases/tag/v3.1.0-car.7-r108)（APK SHA `69c2d88b…`）
