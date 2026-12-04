# R105 诊断上传抗断网与录音离线补传发布

版本 `3.1.0-car.7-r105` / versionCode `77`，PR #10 已由合并提交 `ae3d9e0e445104f14bdef024c78dddcfeacada12` 合入 `main`，修复提交 `702b1e9f03aa13ba6c6f1e86cb627727bc004dbd`。

## 功能与修复

- 诊断上传强制 HTTP/1.1 并优先使用 IPv4，降低移动蜂窝 NAT 复用断流与无 IPv6 路由导致的 `SocketException`。
- 主通道（复用 DoH/代理）抛 `IOException` 时，自动改用 `Proxy.NO_PROXY` + 系统 IPv4 的直连客户端重试一次。
- `lastError` 从类名升级为“异常类名: 具体 message”，便于设置页直接定位网络根因。
- 录音分片落盘时同步写入 `.m4a.json` 旁路元数据，上传成功后成对清理；新增 `retryPendingUploads()`，在日志上传成功或「立即上传」时补传滞留分片（单次最多 6 段，断网即提前退出）。
- R104 遗留的无 sidecar 分片在补传前自动迁移；sidecar 损坏但音频仍可恢复时保留分片而不是删除。
- 旁路元数据不写剧名，公开音频索引维持 R104 隐私边界。
- 音频模式切换写入 `audio_mode_set mode=… label=… gain=…%` 事件。
- 录音器在 `DiagLog.start()` 时绑定 application Context，冷启动后直接点「立即上传」也能补传既有队列。

## 验证

- `:app:assemblePythonRelease` 成功，Chaquopy 使用 Python 3.8；主机回归在 PR 分支与合入后的 `main` 上均为 `ALL_HOST_TESTS_PASS`。
- B01 APK 门禁通过：`minSdk=32`、`arm64-v8a` only、`B01_APK_PASS`。
- 最终签名包 64,856,950 字节，SHA-256 `914a2202aa1f39a0e17344e31c50b30980cd8b8de9d00e2d6df993aab62bf42b`；签名证书 SHA-256 `2feb63c511cd725795cadc8fa890f9cbc754fe59c0bbfe0787ac33f94f44fa9c`。
- vm1（MuMu Android 15）显示门禁 `CAR_DISPLAY_PASS`：物理 1620×2880、density 160、无 override、逻辑/输入/窗口 2880×1620。
- 设备安装的 `base.apk` 摘要与候选发布包一致（`914a2202…`），冷启动后 `HomeActivity` 前台、PID 稳定、crash buffer 为空。
- 在线阶段日志批次与音频记录均到达 R2；`latest.json` 与 `audio_latest.json` 的 `appVersion` 为 `3.1.0-car.7-r105`，音频记录不含 `title` 字段。
- 直连回退在设备上真实触发并留痕：`primary transport failed (UnknownHostException: Unable to resolve host "dl.736.de5.n…), retrying direct IPv4 HTTP/1.1`。
- 断网阶段：注入的 4,096 字节合成分片被保留（`RETAINED_WHILE_OFFLINE`），补传记录 `cabin_audio_upload_failed bytes=4096`；网络恢复后同一分片补传成功并成对清理（`cabin_audio_uploaded … bytes=4096`）。
- 收尾：机主 R104 包已按原备份还原（`bd237652…`、versionCode 76），临时测试用户已删除，旋转与显示恢复 `free/default`，vm1 租约已释放。

## 边界与遗留

- MuMu 只证明功能代理与几何；真车蜂窝网络、OEM 安装/后台策略与主观听感仍需 B01 实车确认。
- 本轮断网验证走的是“设备侧关网络”，不是运营商弱网；`SocketException` 的真实蜂窝复现依赖实车日志。
- 音频模式事件只做了代码与构建核对，未在设备上通过播放器界面切换复验。
- 补传验收使用了 4,096 字节合成音频分片（`audioMode=合成`）。该记录按机主既有 device id 落在公开音频索引，用于证明离线队列与补传链路；它不是用户录音。
- `DIAGLOG.CLIENT_VERSION` 仍为 `diag-public-r103`，属日志协议标识，本轮未改。

## 发布

- R2 主通道：[latest.json](https://dl.736.de5.net/tvboxos-car-2880/latest.json)
- R2 历史清单：[3.1.0-car.7-r105.json](https://dl.736.de5.net/tvboxos-car-2880/history/3.1.0-car.7-r105.json)
- R2 APK：[TVBox-Original-Feature-3.1.0-car.7-r105.apk](https://dl.736.de5.net/tvboxos-car-2880/TVBox-Original-Feature-3.1.0-car.7-r105.apk)
- GitHub Release：[v3.1.0-car.7-r105](https://github.com/736368217/tvboxos-car-2880/releases/tag/v3.1.0-car.7-r105)

完整回读见 [r105-release-verification.json](../reports/r105-release-verification.json)。
