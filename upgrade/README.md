# 可信管理平台 (TPCM) 升级套件目录（`upgrade/`）

本目录统一收口平台版本升级所需的打包脚本、增量 SQL 模板、服务端升级/回滚脚本及运行时组件（JDK/Nginx）升级脚本。

## 目录结构

```text
upgrade/
├── README.md                  # 本使用说明、包结构规范与运维指引
├── upgrade.sql.example        # 增量升级 SQL 标准幂等写法示范模板
├── build-upgrade-package.sh   # 研发一键打包脚本（产物输出至 upgrade/packages/）
├── upgrade.sh                 # 服务端升级与回滚脚本（部署于 /opt/trusttpcm/scripts/upgrade.sh）
├── upgrade-runtime.sh         # 服务端 JDK / Nginx CLI 运维升级脚本
└── packages/                  # 打包生成的 .tar.gz 与 .sha256.txt 输出目录
```

## 标准升级包内部结构规范

```text
tpcm-upgrade-1.0.1.0.tar.gz
├── manifest.json                 # 【必填】版本元数据与逐文件 SHA-256 清单（version, releaseNotes, buildTime, checksumAlg, files）
├── backend/
│   └── tpcm-admin.jar            # 【可选】后端 FatJAR（由 tpcm-backend 执行 mvn package 生成）
├── frontend/
│   └── dist/                     # 【可选】前端静态产物（由 tpcm-frontend 执行 pnpm run build 生成）
└── sql/
    └── upgrade.sql               # 【可选】幂等增量 SQL（执行前强制 pg_dump，遵循跨库无 DB 时间函数规范）
```

> **校验说明**：`build-upgrade-package.sh` 会自动计算全部产物文件的 SHA-256 写入 `manifest.json.files`；Web 后台上传时无需人工填写摘要，服务端自动逐文件强校验并在执行升级前复核整包摘要。包外 `.sha256.txt` 仅供 SSH 线下核对。

## 完整打包流程

```bash
# 1. 编译后端 FatJAR
cd tpcm-backend && mvn clean package -DskipTests && cd ..

# 2. 编译前端 dist
cd tpcm-frontend && pnpm run build && cd ..

# 3. 一键打包（输出至 upgrade/packages/）
./upgrade/build-upgrade-package.sh --version 1.0.1.0 --notes "本次升级说明" --all
```

## 服务端路径与应急命令

- 升级包上传暂存与日志：`/opt/trusttpcm/data/upgrades/`
- 升级备份快照（用于一键回退）：`/opt/trusttpcm/data/backups/upg_<记录ID>/`
- 离线软件包仓库：`/opt/trusttpcm/data/packages/`

```bash
# SSH 手动应急升级
PG_HOST=127.0.0.1 PG_PORT=5432 PG_DB=actrust_db PG_USER=actrust PG_PASS='TrustDB@15793' \
  /opt/trusttpcm/scripts/upgrade.sh manual-apply /opt/trusttpcm/data/packages/tpcm-upgrade-1.0.1.0.tar.gz

# SSH 手动回退上一版
/opt/trusttpcm/scripts/upgrade.sh manual-rollback

# Nginx / JDK 离线升级
/opt/trusttpcm/scripts/upgrade-runtime.sh nginx /opt/trusttpcm/data/packages/nginx-1.26.4.tar.gz
/opt/trusttpcm/scripts/upgrade-runtime.sh jdk   /opt/trusttpcm/data/packages/trustjdk-new.tar.gz
```
