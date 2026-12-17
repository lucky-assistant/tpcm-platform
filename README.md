# 可信管理平台（`tpcm-platform`）

企业级可信计算与安全管理平台，采用前后端分离架构、国密算法全链路防护（SM2/SM3/SM4）、三员分立默认架子与权限码驱动 RBAC（`sysadmin` / `secadmin` / `audadmin` + 内置 `admin` 最高权）以及面向未来多服务拆分的可扩展裸机运维体系。

## 核心技术与基线

| 维度 | 说明 |
| :--- | :--- |
| **后端工程** | `tpcm-backend/`（Java 21 + Spring Boot 4.0 + Spring Security 7 + MyBatis-Plus 3.5 + Log4j2 + Quartz + Netty），根包名 `com.acjs.tpcm` |
| **后端 5 模块** | `tpcm-common` / `tpcm-framework` / `tpcm-system` / `tpcm-biz` / `tpcm-admin`（监听 `127.0.0.1:9919`，统一上下文前缀 `/tpcm`） |
| **前端工程** | `tpcm-frontend/`（Vue 3 + Vite 8 + TypeScript + Pinia + Element Plus + `sm-crypto-v2`） |
| **Web 入口** | Nginx 单向 HTTPS：HTTP `8755` 自动 301 跳转 HTTPS `8891`（独立自签 RSA 证书） |
| **终端长连接** | 内置 Netty TCP 服务默认关闭，开启后监听 `9010`（证书独立规划于 `/opt/trusttpcm/certs/netty/`，与 Nginx 隔离） |
| **数据库 & 缓存** | 默认 PostgreSQL（保留 MariaDB 兼容），库 `actrust_db`、用户 `actrust`；Redis 7 缓存与会话底座（键前缀 `tpcm:*`） |
| **生产部署目录** | `/opt/trusttpcm/`（多服务区 `services/*` + 统一数据仓库 `data/{uploads,upgrades,backups,packages,temp}` + 宿主机 `trustjdk`） |

## 仓库目录结构

```text
tpcm-platform/
├── tpcm-backend/        # 后端 Maven 多模块工程（com.acjs.tpcm）
├── tpcm-frontend/       # 前端 Vue 3 + TypeScript 工程
├── deploy/              # 裸机部署脚本与生产外部配置模板（deploy/baremetal & deploy/config）
├── nginx/               # Nginx 配置（8755->8891, /tpcm 反代）与单向 HTTPS RSA 证书生成脚本
├── sql/                 # PostgreSQL 与 MariaDB 初始化脚本及本地开发 Docker Compose
├── upgrade/             # 版本升级包打包脚本、服务端升级/回滚脚本与运行时升级脚本
└── docs/                # 8 篇核心技术与运维文档
```

## 内置账号与三员分立

初始化脚本预置 4 个受代码层硬保护的内置账号（均不可删除、不可停用，初始密码均为 **`Trust@14723`**，**首次登录强制要求修改密码**）：

| 登录账号 | 角色编码 | 角色名称 | 职责范围 |
| :--- | :--- | :--- | :--- |
| `admin` | `super_admin` | 超级管理员 | 全站最高权免配直通（唯一可建/管超管账号与分配 `super_admin`） |
| `sysadmin` | `sys_admin` | 系统管理员 | 组织部门、用户基础账号维护（默认不含 `sys:user:assign-role`）、菜单、字典、定时任务、系统升级、运行监控 |
| `secadmin` | `sec_admin` | 安全保密管理员 | 角色与权限授权、用户角色分配（含 `sys:user:assign-role`，默认不含增删用户）、安全策略参数、第三方凭证 |
| `audadmin` | `aud_admin` | 安全审计员 | 仅拥有安全审计中心日志查看与导出权限 |

## 核心文档导航

- [00-快速启动与开发指南](docs/00-快速启动与开发指南.md)
- [01-系统总体架构设计文档](docs/01-系统总体架构设计文档.md)
- [02-数据库设计规范与14张核心表字典文档](docs/02-数据库设计规范与14张核心表字典文档.md)
- [03-系统功能说明与三员分立RBAC权限设计文档](docs/03-系统功能说明与三员分立RBAC权限设计文档.md)
- [06-API接口契约、匿名放行与第三方OpenAPI鉴权文档](docs/06-API接口契约、匿名放行与第三方OpenAPI鉴权文档.md)
- [08-HTTPS证书、Netty终端通信与NTP安全运维手册](docs/08-HTTPS证书、Netty终端通信与NTP安全运维手册.md)
- [14-生产部署与运维交付手册](docs/14-生产部署与运维交付手册.md)
- [18-系统版本升级管理与运行时组件运维指南](docs/18-系统版本升级管理与运行时组件运维指南.md)
