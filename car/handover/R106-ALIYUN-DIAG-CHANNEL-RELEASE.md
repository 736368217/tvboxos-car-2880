# R106 诊断上传阿里云直连 + 诊断包导出发布

版本 `3.1.0-car.7-r106` / versionCode `78`。

- PR #11（`fix/r106-diag-export-recording-speed-ui-startup`）已合入 `main`，合并提交 `3a668c7cfea1926e9e0be1a56d02d88fac320456`，合入前修复提交 `69704a7f`。
- 阿里云直连通道：`cb4d37d5`（主通道 + R2 兜底）与 `4f82a7e5`（回落 5 分钟后重试主通道）。

## 这轮解决什么

实车反馈：国内蜂窝直连 `dl.736.de5.net` 稳定触发 `SocketException: Connection reset`（TLS 握手被 RST），日志与录音长期拿不出来。本轮把诊断上传主通道换成自有阿里云服务器直连，原域名降为备用。

### 服务端（阿里云轻量应用服务器 47.98.97.102）

- 代码 `/opt/tvbox-diag/server.py`：Python 3 标准库实现的 R2 兼容协议（`PUT /logs/tvboxos-car-2880/...` 需 `X-Upload-Token`，公开 `GET` 回读），原子落盘（临时文件 `replace`），单请求上限 1 MiB。
- systemd 单元 `tvbox-diag.service`：只监听 `127.0.0.1:7081`，令牌放 `/etc/tvbox-diag.env`（0600），`NoNewPrivileges`/`ProtectSystem=strict`/`ReadWritePaths=/var/lib/tvbox-diag`。
- nginx 新增 `server_name 47.98.97.102` 的 80 端口站点，用 `location ^~ /logs/tvboxos-car-2880/` 反代到 7081；**不改动**已有 `173070.xyz` / `dsh-*` / `turnloom` 站点，也不占用被 frps 使用的 7080。
- `/etc/cron.daily/tvbox-diag-cleanup`：保留 `*latest.json`，删除 14 天前的历史日志与录音。
- 可复现的部署文件已随仓库保存：`car/handover/aliyun-diag/`（`server.py`、`tvbox-diag.service`、`tvbox-diag.conf`、`tvbox-diag-cleanup`、`tvbox-diag.env.example`，不含任何令牌）。
- 部署自检（公网、真实路径）：正确令牌 `PUT` → 200，公开 `GET` → 原文，错误令牌 → 403，路径穿越 → 404，缺失对象 → 404。

### 客户端

- `DiagLog` 主通道 `http://47.98.97.102/`，备用 `https://dl.736.de5.net/`；写失败先重试当前通道、再换另一条，成功后把 `activeBase` 粘在可用通道上，公开索引里的 `sourceJson`/`sourceGzip`/`dateIndex`/`latestUrl` 与实际落盘主机同源。
- 回落到备用后每 5 分钟（`PRIMARY_RETRY_MS`）重试一次主通道，避免长期粘在备用链上；切换会在 logcat 与本地滚动日志留 `channel switched to ...` / `diag channel=...`。
- 读索引同样按通道顺序尝试，404 换通道，避免主备分叉时读不到。
- PR #11 带来的「导出诊断包」（本地 ZIP / 局域网 `/diag.zip`）在本轮补了两处：`/diag.zip` 必须带只写令牌才可下载（此前同网段任意人可取走日志与实车录音），导出压缩改到后台线程（本地缓存上限 32 MB，原实现在主线程压缩有 ANR 风险）。

## 验证

- 主机回归 `ALL_HOST_TESTS_PASS`；`:app:assemblePythonRelease` 成功；`B01_APK_PASS`（minSdk 32 / arm64-v8a only）。
- 最终签名包 64,865,142 字节，SHA-256 `d2e72815d699b7624dd919c51e0cd72a8b7030921e769a399dac4b8914623d2e`，签名证书 `2feb63c5…`（未更换）。
- vm1（MuMu Android 15）安装包 SHA 与候选一致，versionCode 78；`CAR_DISPLAY_PASS`（2880×1620 / d160 / 无 override）；冷启动 `HomeActivity` 前台、crash buffer 为空。
- 阿里云落盘证据（本轮三次连续批次）：`upload ok ... base=http://47.98.97.102/`，服务器 `/var/lib/tvbox-diag/logs/tvboxos-car-2880/` 出现 `latest.json`（`appVersion=3.1.0-car.7-r106`）、`records/`、`dates/` 与 4,096 字节录音分片，最终 records=10 / gzip=8。
- 回落证据：临时 `systemctl stop tvbox-diag` 后，logcat 记录 `channel switched to https://dl.736.de5.net/`，同批次改用 R2 上传成功（`base=https://dl.736.de5.net/`）；恢复服务后新批次回到阿里云。
- 收尾：机主 R104 包按备份还原（`bd237652…`、versionCode 76），显示恢复 `free`/`accelerometer_rotation=1`，vm1 租约已释放。

## 边界与遗留

- 真车蜂窝仍未实测：本轮是 MuMu（NAT 出网）验证功能链路，不能替代 B01 实车在 4G/5G 下的表现。
- 主通道是 **HTTP 明文**（`http://47.98.97.102/`）：明文策略已在 manifest 全局放行；写入靠 `X-Upload-Token` 保护，读取按设计公开（与原 R2 公开索引同一边界）。若后续要 TLS，需要域名 + 证书，且要重新评估 SNI 是否被干扰。
- 阿里云 IP 与端口硬编码在 APK 内，换机/换 IP 需重新发版。
- 服务器侧目前是单进程 Python，无并发限流；日志前缀公开可读，勿把令牌写进任何公开对象。
- 回落时若 R2 的公开索引写不进去，会留下 `pending_index.json` 并暂缓后续批次；这是既有行为，本轮未改（真车弱网下建议观察是否需要改为双写索引）。
- 音频模式事件仍只有代码与构建核对，未在设备上通过播放器界面切换复验。

## 发布

- R2 主通道：[latest.json](https://dl.736.de5.net/tvboxos-car-2880/latest.json)
- R2 历史清单：[3.1.0-car.7-r106.json](https://dl.736.de5.net/tvboxos-car-2880/history/3.1.0-car.7-r106.json)
- R2 APK：[TVBox-Original-Feature-3.1.0-car.7-r106.apk](https://dl.736.de5.net/tvboxos-car-2880/TVBox-Original-Feature-3.1.0-car.7-r106.apk)
- GitHub Release：[v3.1.0-car.7-r106](https://github.com/736368217/tvboxos-car-2880/releases/tag/v3.1.0-car.7-r106)
- 诊断日志（新主通道）：`http://47.98.97.102/logs/tvboxos-car-2880/latest.json`

完整回读见 [r106-release-verification.json](../reports/r106-release-verification.json)。
