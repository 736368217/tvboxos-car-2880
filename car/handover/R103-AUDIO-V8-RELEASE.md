# R103 音频引擎 V8 与播放增强交接

版本 `3.1.0-car.7-r103` / versionCode `75`，合并提交 `8518911675cf8c68962c94c8d183618fe6a81dc7`。本轮按用户要求处理并合入 PR #5、#6、#7、#8。

## 功能

- 音频 v7：低电平片源提升、非对称程序跟踪、DiagLog OkHttp/DoH 传输。
- 音频 V8「智能人声」：K-weighting、对白门控响度、三频段处理、Mid/Side 中置托举和 15 ms lookahead 限幅；保留原始声音、车载均衡、高速压缩三档。
- ExoPlayer：车载预缓冲、HLS 弱网重试和 GitHub CDN 直连冷却后的粘性镜像优先。
- 播放页：超分与补帧合并为「超分补帧开/关」单按钮；档位移至高级设置，关闭后保留档位偏好。

## 验证

- `:app:assemblePythonRelease` 成功，B01 APK 门禁通过。
- 主机回归：28 个项目测试全部通过，`ALL_HOST_TESTS_PASS`；V8 `AudioDynamicsHostTest PASS checks=84`。
- MuMu Android 15、2880×1620、density 160、双集本地样片：最终组合包通过 **99 项、0 失败**，覆盖 V8 实际 PCM 管线、三档音量、超分补帧单按钮、高级设置档位行、换集、滤镜、字幕、后台和冷启动。
- 最终签名包：64,832,374 字节，SHA-256 `5096ef2d74db4b3a05d15fb845bfdd944405ac9bc6e2090a1abaf1278e80ca67`，签名证书 SHA-256 `2feb63c511cd725795cadc8fa890f9cbc754fe59c0bbfe0787ac33f94f44fa9c`。

## 发布

- R2：`https://dl.736.de5.net/tvboxos-car-2880/latest.json`
- GitHub Release：`https://github.com/736368217/tvboxos-car-2880/releases/tag/v3.1.0-car.7-r103`
- 两端整包回读均为 64,832,374 字节和同一 SHA-256，详细回执见 [r103-release-verification.json](../reports/r103-release-verification.json)。

零跑 B01 真车硬件、车机网络和主观听感仍需实车验证。本轮使用 MuMu 与本地双集样片。
