# r101 与 CarClash 边缘返回联调

MuMu Android 15，独立空白实例，联调视口 2880×1620、density 160（模拟器覆盖设置）。TVBox 与 CarClash 均按各自正式包名安装，设备上两份 `base.apk` 的摘要与发布包一致。

| 应用 | 版本 | 源提交 | APK SHA-256 |
| --- | --- | --- | --- |
| TVBox | `3.1.0-car.7-r101` / 73 | `c1826ea4959699463628785876595c888f5a65ea` | `4997522893e761f21f9394c85d2eac9a6cea2f6dc96ead03da7d350736ef495f` |
| CarClash | `2.11.67` / 211067 | `ddd89ee64f87846b350fc1f30e163d63a6ab5fd5` | `90ebb6bf401d1a3dd74be81f3ff1d9e6f1f5dd99e6af556ad468a7b399df6dd6` |

CarClash 的 `:app:assembleMetaRelease` 通过，锁定的 Go 子模块为 `3f27ef39f8c96bbfbc8b0b9bb10f5c9ef60149d8`。APK 为 ARM64，49,060,714 字节，签名证书 SHA-256 `2feb63c511cd725795cadc8fa890f9cbc754fe59c0bbfe0787ac33f94f44fa9c`，与 TVBox 使用同一张调试证书。

| 操作 | 无障碍服务 | CarClash 手势 | TVBox 高级设置 | 左侧滑动 |
| --- | --- | --- | --- | --- |
| 安装 CarClash 前 | 无 | — | `carclash 未检测到 · 亮度关` | 设置返回首页 |
| 启用服务，保留默认值 | 开，已绑定 | 关 | `carclash 应用内关闭 · 亮度关` | 设置返回首页 |
| CarClash 工具页切开 | 保持开启 | 开 | `carclash 接管中 · 亮度关` | 设置返回首页 |
| CarClash 工具页切回关 | 保持开启 | 关 | `carclash 应用内关闭 · 亮度关` | 设置返回首页 |

CarClash 日志记录 `overlays applied (enabled)` 与 `overlays removed (disabled)`。同证书的独立测试包 `com.tvbox.edgecaller` 用准确的方法名和空参数查询，收到 Provider 的 `SecurityException`，原生断言输出 `PASS provider rejected same-cert different-package caller`。两款应用及测试包的崩溃记录数为 0。

## 更新通道

`2.11.67` 同时发布到 R2 清单 `https://dl.736.de5.net/carclash-hybrid/latest.json` 与私有仓库 GitHub Release `v2.11.67`（APK 与 `.sha256`）。两个通道的整包下载均为 49,060,714 字节、摘要与签名一致，见[发布回执](carclash-2.11.67-verification.json)。

客户端路径在同一实例上实测：先安装车主现用的 `2.11.64`，App 侧栏出现「新版本 2.11.67 · 点按更新」，设置页显示「发现新版本 2.11.67 · 46.8 MB」。点按后完成下载与摘要校验并拉起系统安装器，安装完成 `versionCode=211067`，设备 `base.apk` 摘要等于发布包。整个过程未手动指定下载地址，走的是 App 内置的 R2 清单。

测试包与旧版已卸载，实例显示与无障碍配置已恢复，机主实例上的应用未被改动。CarClash 源码推送到私有仓库的 `feat/tvbox-edgeback-status` 分支并已快进 `main`。
