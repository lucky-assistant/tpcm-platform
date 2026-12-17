#!/usr/bin/env bash
# ============================================================================
# 裸机一键安装与初始化部署脚本 (/opt/trusttpcm/install.sh)
# 适用系统：Ubuntu 20.04 / 22.04 / 24.04 LTS (x86_64 / aarch64)
# 核心特性：
#   1. 统一部署目录 /opt/trusttpcm（支持多后端服务 services/<name>/ 扩展）；
#   2. 统一数据与离线包仓库 /opt/trusttpcm/data/{uploads,upgrades,backups,packages,temp}；
#   3. 自动探测并复用宿主机现有 trustjdk（软链至 /opt/trusttpcm/jdk）；
#   4. 安装 PostgreSQL 与 Redis（注册为系统原生 systemd 服务），初始化 actrust_db；
#   5. 独立托管 Nginx（HTTP 8755 -> HTTPS 8891，独立自签 RSA 证书，单向 HTTPS）；
#   6. 应用与 Nginx 全部采用脚本启停并配置开机自启脚本。
# ============================================================================
set -euo pipefail

BASE_DIR="/opt/trusttpcm"
PG_USER="${PG_USER:-actrust}"
PG_PASS="${PG_PASS:-TrustDB@15793}"
PG_DB="${PG_DB:-actrust_db}"
REDIS_PASS="${REDIS_PASS:-TrustRedis@15793}"
CERT_IP="${CERT_IP:-127.0.0.1}"
CERT_DAYS="${CERT_DAYS:-3650}"
TRUSTJDK_PATH="${TRUSTJDK_PATH:-}"

if [[ "$(id -u)" -ne 0 ]]; then
  echo "[ERROR] 请使用 root 用户执行安装脚本！"
  exit 1
fi

echo "[1/7] 创建 /opt/trusttpcm 多服务与统一数据目录结构..."
mkdir -p "${BASE_DIR}"/{nginx/sbin,nginx/conf/certs,nginx/logs,frontend/dist,services/tpcm-admin/config,services/tpcm-admin/logs,certs/netty,scripts,sql,data/uploads,data/upgrades,data/backups,data/packages,data/temp}

echo "[2/7] 探测并绑定宿主机现有 trustjdk -> ${BASE_DIR}/jdk ..."
if [[ ! -x "${BASE_DIR}/jdk/bin/java" ]]; then
  FOUND_JDK="${TRUSTJDK_PATH}"
  if [[ -z "${FOUND_JDK}" ]]; then
    for cand in /opt/trusttpcm/trustjdk /opt/trustjdk /usr/local/trustjdk /usr/lib/jvm/trustjdk /opt/jdk/trustjdk; do
      if [[ -x "${cand}/bin/java" ]]; then
        FOUND_JDK="${cand}"
        break
      fi
    done
  fi
  if [[ -z "${FOUND_JDK}" ]]; then
    FOUND_JAVA="$(find /opt /usr/local /usr/lib/jvm /root /home -maxdepth 4 -path "*trust*jdk*/bin/java" -type f 2>/dev/null | head -n 1 || true)"
    if [[ -n "${FOUND_JAVA}" ]]; then
      FOUND_JDK="$(dirname "$(dirname "${FOUND_JAVA}")")"
    fi
  fi
  if [[ -z "${FOUND_JDK}" && -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/java" ]]; then
    FOUND_JDK="${JAVA_HOME}"
  fi
  if [[ -z "${FOUND_JDK}" ]]; then
    echo "[ERROR] 未自动发现 trustjdk！请通过环境变量指定路径后重试，例如：TRUSTJDK_PATH=/opt/trustjdk $0"
    exit 1
  fi
  rm -rf "${BASE_DIR}/jdk"
  ln -s "${FOUND_JDK}" "${BASE_DIR}/jdk"
  echo "      已软链 ${BASE_DIR}/jdk -> ${FOUND_JDK}"
fi
"${BASE_DIR}/jdk/bin/java" -version

echo "[3/7] 安装缺失中间件（PostgreSQL、Redis、Nginx、OpenSSL、Curl、Cron）..."
export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get install -y -qq postgresql postgresql-contrib redis-server nginx openssl curl cron unzip

# 禁用系统默认 nginx systemd 服务，交由 /opt/trusttpcm/nginx/nginx.sh 独占管理
systemctl disable --now nginx 2>/dev/null || true

echo "[4/7] 配置 PostgreSQL (${PG_DB} / ${PG_USER}) 与 Redis（systemd 原生服务）..."
systemctl enable --now postgresql
su - postgres -c "psql -tc \"SELECT 1 FROM pg_roles WHERE rolname='${PG_USER}'\" | grep -q 1 || psql -c \"CREATE USER ${PG_USER} WITH PASSWORD '${PG_PASS}';\""
su - postgres -c "psql -c \"ALTER USER ${PG_USER} WITH PASSWORD '${PG_PASS}';\""
su - postgres -c "psql -tc \"SELECT 1 FROM pg_database WHERE datname='${PG_DB}'\" | grep -q 1 || psql -c \"CREATE DATABASE ${PG_DB} OWNER ${PG_USER} ENCODING 'UTF8';\""
su - postgres -c "psql -c \"GRANT ALL PRIVILEGES ON DATABASE ${PG_DB} TO ${PG_USER};\""
su - postgres -c "psql -d ${PG_DB} -c \"GRANT ALL ON SCHEMA public TO ${PG_USER};\""

if [[ -f "${BASE_DIR}/sql/init_postgresql.sql" ]]; then
  TABLE_CNT="$(PGPASSWORD="${PG_PASS}" psql -h 127.0.0.1 -U "${PG_USER}" -d "${PG_DB}" -tAc "SELECT count(*) FROM information_schema.tables WHERE table_schema='public';" 2>/dev/null || echo 0)"
  if [[ "${TABLE_CNT}" -eq 0 ]]; then
    PGPASSWORD="${PG_PASS}" psql -h 127.0.0.1 -U "${PG_USER}" -d "${PG_DB}" -v ON_ERROR_STOP=1 -f "${BASE_DIR}/sql/init_postgresql.sql" >/dev/null
    echo "      已导入初始化 SQL 脚本 (${BASE_DIR}/sql/init_postgresql.sql)"
  else
    echo "      数据库 ${PG_DB} 已存在 ${TABLE_CNT} 张表，跳过重复导入"
  fi
fi

# 配置 Redis 认证密码并绑定本机回环（systemd 自启）
REDIS_CONF="/etc/redis/redis.conf"
if [[ -f "${REDIS_CONF}" ]]; then
  sed -i '/^[#[:space:]]*requirepass /d' "${REDIS_CONF}"
  echo "requirepass ${REDIS_PASS}" >> "${REDIS_CONF}"
  sed -i 's/^bind 0\.0\.0\.0.*/bind 127.0.0.1 ::1/' "${REDIS_CONF}"
fi
systemctl enable --now redis-server
systemctl restart redis-server

echo "[5/7] 装配专属 Nginx 目录 (${BASE_DIR}/nginx) 与独立 RSA 证书..."
if [[ ! -x "${BASE_DIR}/nginx/sbin/nginx" ]]; then
  # 优先检测 data/packages 中是否放有源码包；否则绑定系统 nginx 二进制（配置/日志/证书完全隔离在 /opt/trusttpcm/nginx）
  NGINX_TAR="$(find "${BASE_DIR}/data/packages" -maxdepth 1 -name "nginx-*.tar.gz" -type f 2>/dev/null | head -n 1 || true)"
  if [[ -n "${NGINX_TAR}" ]]; then
    apt-get install -y -qq build-essential libpcre2-dev zlib1g-dev libssl-dev
    WORK_DIR="$(mktemp -d)"
    tar -xzf "${NGINX_TAR}" -C "${WORK_DIR}"
    SRC_DIR="$(find "${WORK_DIR}" -mindepth 1 -maxdepth 1 -type d | head -n 1)"
    (cd "${SRC_DIR}" && ./configure --prefix="${BASE_DIR}/nginx" --with-http_ssl_module --with-http_v2_module --with-http_gzip_static_module --with-http_stub_status_module && make -j"$(nproc)" && make install)
    rm -rf "${WORK_DIR}"
  else
    ln -sf "$(command -v nginx)" "${BASE_DIR}/nginx/sbin/nginx"
  fi
fi

if [[ ! -f "${BASE_DIR}/nginx/conf/mime.types" && -f /etc/nginx/mime.types ]]; then
  cp -f /etc/nginx/mime.types "${BASE_DIR}/nginx/conf/mime.types"
fi

if [[ ! -f "${BASE_DIR}/nginx/conf/certs/server.crt" ]]; then
  openssl req -x509 -nodes -days "${CERT_DAYS}" -newkey rsa:2048 \
    -keyout "${BASE_DIR}/nginx/conf/certs/server.key" \
    -out "${BASE_DIR}/nginx/conf/certs/server.crt" \
    -subj "/C=CN/ST=Beijing/L=Beijing/O=ACJS_CA/OU=ACJS/CN=${CERT_IP}" \
    -addext "basicConstraints=critical,CA:false" \
    -addext "keyUsage=critical,digitalSignature,keyEncipherment" \
    -addext "extendedKeyUsage=serverAuth" \
    -addext "subjectAltName=IP:127.0.0.1,DNS:localhost,DNS:tpcm.local" 2>/dev/null
  chmod 600 "${BASE_DIR}/nginx/conf/certs/server.key"
  chmod 644 "${BASE_DIR}/nginx/conf/certs/server.crt"
  echo "      已生成 Nginx 单向 HTTPS 自签名 RSA 2048 证书 (CN=${CERT_IP}, DAYS=${CERT_DAYS})"
fi

echo "[6/7] 放行防火墙端口（8755 / 8891，如已启用 ufw）并设置脚本权限..."
if command -v ufw >/dev/null 2>&1 && ufw status | grep -qi "Status: active"; then
  ufw allow 8755/tcp >/dev/null 2>&1 || true
  ufw allow 8891/tcp >/dev/null 2>&1 || true
fi

chmod +x "${BASE_DIR}/tpcm.sh" \
  "${BASE_DIR}/uninstall.sh" \
  "${BASE_DIR}/nginx/nginx.sh" \
  "${BASE_DIR}/services/"*/service.sh \
  "${BASE_DIR}/scripts/"*.sh 2>/dev/null || true

echo "[7/7] 开启开机自启并启动全部服务..."
"${BASE_DIR}/tpcm.sh" enable-autostart
"${BASE_DIR}/tpcm.sh" restart all
"${BASE_DIR}/tpcm.sh" status
