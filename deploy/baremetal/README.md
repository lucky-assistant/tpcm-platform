# 可信管理平台 (TPCM) 裸机纯脚本运维套件（`deploy/baremetal/`）

本目录提供面向 `/opt/trusttpcm` 的**多服务可扩展裸机运维套件**：PostgreSQL 与 Redis 使用系统原生 `systemd` 服务保障数据安全刷盘与自启，全部后端服务与 Nginx 均采用纯脚本启停并由 `/opt/trusttpcm/tpcm.sh` 统一编排。

| 脚本 | 部署目标路径 | 职责说明 |
| :--- | :--- | :--- |
| `install.sh` | `/opt/trusttpcm/install.sh` | 自动绑定宿主机 `trustjdk`、安装配置 PG/Redis/Nginx、生成单向 HTTPS RSA 证书、导入初始化 SQL 并拉起服务 |
| `tpcm.sh` | `/opt/trusttpcm/tpcm.sh` | 应用层总控：`start\|stop\|restart\|reload\|status\|boot\|enable-autostart\|disable-autostart`（管理 `services/*/service.sh`、Nginx 及开机自启；PG/Redis 由 `systemd` 直接管理） |
| `service.sh` + `service.env` | `/opt/trusttpcm/services/tpcm-admin/` | 后端微服务通用启停与健康探活脚本（默认传 `-DLOG_CONSOLE_LEVEL=OFF` 关闭生产控制台双写，防止 `console.log` 无限膨胀，可在 `service.env` 覆盖）；未来拆分新服务只需新建 `services/<新服务名>/` 并复制本模板即可自动纳管 |
| `nginx.sh` | `/opt/trusttpcm/nginx/nginx.sh` | Nginx 独立启停与平滑重载（HTTP `8755` 自动跳转 HTTPS `8891`） |
| `generate-netty-cert.sh` | 仅留本地工作空间（按需上传） | 生成后端 Netty (`9010`) 独立根 CA 与服务端证书至 `/opt/trusttpcm/certs/netty/`（与 Nginx 证书隔离） |
| `uninstall.sh` | `/opt/trusttpcm/uninstall.sh` | 高强度口令 SHA-256 校验 + `YES` 二次确认卸载（支持 `--purge-middleware`） |
