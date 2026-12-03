# R104 车速探针与车内诊断录音发布

版本 `3.1.0-car.7-r104` / versionCode `76`，修复提交 `0d44011a75eb6009f04de6987decf6f6e3acaf53`，PR #9 已由合并提交 `96ac7f8028b46ca81366ab68b8cafafd14f420c0` 合入 `main`。

## 功能与修复

- 车速探针读取 `HawkConfig.VEHICLE_SPEED_DIAG`：关闭时停止探针，不创建 CarPropertyManager 订阅。
- 非车机环境通过可选 `android.car` 反射运行；缺少 CarService、车速权限或 VHAL 属性时显示可读降级状态。
- 车内诊断录音保持默认关闭。没有 `RECORD_AUDIO` 权限时，点击只发起授权请求，不写入开启偏好。
- 授权后录音只在播放期间运行，播放结束或退出播放释放录音线程。捕获代次令牌阻止停止后的迟到线程覆盖 `IDLE` 状态。
- 本地 AAC 分片、公开索引和日期索引失败时保留待重试文件；日期索引按 `audioUrl` 去重；公开音频记录不写入剧名。

## 验证

- `:app:assemblePythonRelease` 成功，使用 Python 3.8.10；主机回归输出 `ALL_HOST_TESTS_PASS`。
- B01 APK 门禁通过：`minSdk=32`、`arm64-v8a` only，最终签名包 64,852,854 字节。
- 最终 APK SHA-256：`bd237652e450c2f58804570477e405c1fb17c0250d66f6beb1290c17718cb110`。
- 签名证书 SHA-256：`2feb63c511cd725795cadc8fa890f9cbc754fe59c0bbfe0787ac33f94f44fa9c`。
- vm1 显示门禁：物理 1620×2880、density 160、逻辑/输入/窗口 2880×1620、`CAR_DISPLAY_PASS`。
- 录音权限拒绝场景：3/0；授权后模拟播放生命周期：7/0，包含录音线程启动、播放停止释放和 `IDLE` 收口。
- 车速开关与非车机降级场景：2/0；当前 MuMu 没有 `android.car`/CarService，权限拒绝和服务缺失均未导致崩溃。
- 设备实际 `base.apk` SHA、R2 对象和 GitHub asset 均与最终包一致，crash buffer 为空。

## 发布

- R2 主通道：[latest.json](https://dl.736.de5.net/tvboxos-car-2880/latest.json)
- R2 历史清单：[3.1.0-car.7-r104.json](https://dl.736.de5.net/tvboxos-car-2880/history/3.1.0-car.7-r104.json)
- R2 APK：[TVBox-Original-Feature-3.1.0-car.7-r104.apk](https://dl.736.de5.net/tvboxos-car-2880/TVBox-Original-Feature-3.1.0-car.7-r104.apk)
- GitHub Release：[v3.1.0-car.7-r104](https://github.com/736368217/tvboxos-car-2880/releases/tag/v3.1.0-car.7-r104)，标准 APK 资产为 `TVBox-Original-Feature-3.1.0-car.7-r104.apk`。

R2 对象和 GitHub 标准命名 asset 均为 64,852,854 字节及 SHA-256 `bd237652e450c2f58804570477e405c1fb17c0250d66f6beb1290c17718cb110`。GitHub Release 保留同摘要的旧名别名 `r104-final-signed.apk`；客户端优先选择标准 `TVBox` 命名资产。完整回读见 [r104-release-verification.json](../reports/r104-release-verification.json)。

MuMu 只提供功能代理和 B01 几何证据；零跑 B01 真车的 OEM 车速属性、车机麦克风录音链路、车机网络与主观听感仍需实际车机验证。
