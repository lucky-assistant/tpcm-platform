# 08 - HTTPS 证书、Netty 终端通信与 NTP 安全运维手册

## 一、证书信任域隔离原则（重要）

可信管理平台存在两类完全不同的 TLS 场景，**严禁共用同一套根 CA 证书**：

| 维度 | 前端 Nginx Web 入口 (`8891`) | 后端 Netty 终端长连接 (`9010`) |
| :--- | :--- | :--- |
| **认证方向** | **单向 HTTPS**（浏览器校验服务端） | 服务端 TLS / 双向认证 mTLS（客户端与服务端安全建连） |
| **存放路径** | `/opt/trusttpcm/nginx/conf/certs/` | `/opt/trusttpcm/certs/netty/` |
| **生成脚本** | `nginx/certs/generate_cert.sh`（安装时自动生成） | `/opt/trusttpcm/scripts/generate-netty-cert.sh` |
| **隔离原因** | 交付现场常需替换为客户自有域名或商业 CA 证书 | 独立终端信任域，防止 Web 证书替换耦合或跨信任域签发越权 |

## 二、Nginx 单向 HTTPS 证书运维（8755 → 8891）

- HTTP `8755` 端口默认直接 `301` 跳转至 `https://$host:8891$request_uri`；
- HTTPS `8891` 加载 `/opt/trusttpcm/nginx/conf/certs/server.crt` 与 `server.key`（2048 位 RSA，主题默认 `O=ACJS_CA, OU=ACJS, CN=127.0.0.1`，有效期支持参数配置，默认 `3650` 天即 10 年，例如 30 年传入 `10950`）。
- 证书生成与替换命令（详见 `nginx/certs/COMMANDS.md`）：
  ```bash
  /opt/trusttpcm/scripts/generate-nginx-cert.sh /opt/trusttpcm/nginx/conf/certs 10950 127.0.0.1
  /opt/trusttpcm/nginx/nginx.sh reload
  ```

## 三、后端 Netty 终端长连接（端口 `9010`，默认关闭）

- 配置位于 `application.yml` / `/opt/trusttpcm/services/tpcm-admin/config/application-prod.yml`：
  ```yaml
  tpcm:
    netty:
      enabled: false
      port: 9010
      reader-idle-seconds: 90
  ```
- 当后续需要开启客户端长连接并启用 TLS 时：
  1. 执行 `/opt/trusttpcm/scripts/generate-netty-cert.sh /opt/trusttpcm/certs/netty 127.0.0.1 10950` 生成独立的 `ca.crt` / `ca.key` 与 `server.crt` / `server.key`；
  2. 在业务模块实现 `NettyPipelineCustomizer` 挂载 `SslHandler`；
  3. 将 `tpcm.netty.enabled` 调整为 `true` 并重启 `tpcm-admin`。

## 四、NTP 自动校时与防时钟篡改哨兵（默认关闭）

- `tpcm.ntp.enabled`（远程授时）与 `tpcm.ntp.tamper-detect-enabled`（纯断网本地时钟篡改秒级侦测）默认关闭，按需在 `application-prod.yml` 中开启；
- 若以非 root 用户运行并需修改宿主机时间，请配置 `/etc/sudoers.d/tpcm-ntp` 放行 `timedatectl` / `date` / `hwclock`。
