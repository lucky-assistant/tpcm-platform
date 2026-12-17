# 可信管理平台 (TPCM) 裸机部署套件说明（`deploy/`）

本目录提供面向 Ubuntu 生产环境的**纯裸机脚本部署套件**与外部化 YAML 配置模板，统一部署在 **`/opt/trusttpcm`** 下，默认支持 **PostgreSQL** 并兼容 **MariaDB**。

## 目录结构

```text
deploy/
├── README.md                            # 本说明文档
├── config/                              # 生产外部覆盖配置（部署至 /opt/trusttpcm/services/tpcm-admin/config/）
│   ├── application-prod.yml             # 生产连接池、Redis、SM4 密钥、数据路径与 Netty(9010) 配置
│   ├── application-db-pg.yml            # PostgreSQL 数据源配置（默认，actrust / actrust_db）
│   └── application-db-mariadb.yml       # MariaDB/MySQL 可选切换配置（prod,db-mariadb）
└── baremetal/                           # /opt/trusttpcm 裸机运维脚本套件
    ├── README.md                        # 脚本明细表
    ├── install.sh                       # 一键初始化安装（绑定宿主机 trustjdk、安装 PG/Redis/Nginx、生成 RSA 证书）
    ├── tpcm.sh                          # 应用层运维总控（管理 services/* 多微服务、Nginx 及开机自启）
    ├── service.sh                       # 通用后端微服务启停脚本模板
    ├── service.env                      # tpcm-admin 实例环境变量（端口 9919、JVM 参数、探活 URL）
    ├── nginx.sh                         # Nginx 独立启停与平滑重载脚本（8755 -> 8891）
    ├── generate-netty-cert.sh           # 后端 Netty 9010 独立 CA 与服务端证书生成脚本（与 Nginx 隔离）
    └── uninstall.sh                     # 高强度密码校验 + YES 二次确认安全卸载脚本
```

## 快速部署摘要

1. 本地编译后端产物 `tpcm-backend/tpcm-admin/target/tpcm-admin.jar` 与前端产物 `tpcm-frontend/dist/`；
2. 将产物、`deploy/baremetal/*`、`deploy/config/*`、`nginx/nginx.conf`、`sql/init_postgresql.sql`、`upgrade/{upgrade.sh,upgrade-runtime.sh}` 同步至目标机 `/opt/trusttpcm/` 对应目录；
3. 在目标机以 `root` 执行 `/opt/trusttpcm/install.sh` 完成一键初始化与自启拉起；
4. 浏览器访问 `http://<服务器IP>:8755`（自动 301 跳转 `https://<服务器IP>:8891`）。
