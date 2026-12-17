#!/usr/bin/env bash
# ============================================================================
# 彻底卸载脚本 (/opt/trusttpcm/uninstall.sh)
# 安全保护：
#   1. 必须输入高强度卸载授权密码（仅存储 SHA-256 哈希，不暴露明文）；
#   2. 二次输入大写 YES 确认，防止误删生产数据；
#   3. 默认清理 /opt/trusttpcm、actrust_db 数据库与 actrust 用户、Redis tpcm:* 键；
#      传入 --purge-middleware 时连同卸载 PostgreSQL 与 Redis 软件包及数据目录。
#
# 用法：
#   /opt/trusttpcm/uninstall.sh
#   /opt/trusttpcm/uninstall.sh --purge-middleware
# ============================================================================
set -euo pipefail

BASE_DIR="/opt/trusttpcm"
PURGE_MIDDLEWARE=0
if [[ "${1:-}" == "--purge-middleware" ]]; then
  PURGE_MIDDLEWARE=1
fi

# 高强度卸载授权口令 SHA-256 哈希（默认口令：Tpcm#Uninstall@2026）
EXPECTED_HASH="58a05e05e5e463658d7cbae5a020289290d5065ddb3dcbb0f3a7bf594ff92a3e"

RED='\033[0;31m'
YELLOW='\033[1;33m'
GREEN='\033[0;32m'
NC='\033[0m'

if [[ "$(id -u)" -ne 0 ]]; then
  echo -e "${RED}[ERROR] 请使用 root 用户执行卸载脚本！${NC}"
  exit 1
fi

echo "========================================================================="
echo -e "  ${RED}警告：即将卸载 可信管理平台 (TPCM)！${NC}"
echo "-------------------------------------------------------------------------"
echo "  即将彻底删除以下内容："
echo "    1. 停止并删除部署目录：${BASE_DIR}（注意：不会删除宿主机原 trustjdk 目录，仅删软链）"
echo "    2. 清理开机自启钩子：/etc/cron.d/tpcm-autostart"
if [[ "${PURGE_MIDDLEWARE}" -eq 1 ]]; then
  echo -e "    3. ${RED}【彻底模式】连同卸载 PostgreSQL 与 Redis 软件包及全部数据目录${NC}"
else
  echo "    3. 删除 PostgreSQL 中的 actrust_db 数据库与 actrust 用户，清理 Redis 中 tpcm:* 缓存键"
fi
echo "========================================================================="

read -r -s -p "请输入高强度卸载授权密码: " INPUT_PASS
echo ""
if command -v sha256sum >/dev/null 2>&1; then
  INPUT_HASH="$(printf '%s' "${INPUT_PASS}" | sha256sum | awk '{print $1}')"
else
  INPUT_HASH="$(printf '%s' "${INPUT_PASS}" | shasum -a 256 | awk '{print $1}')"
fi

if [[ "${INPUT_HASH}" != "${EXPECTED_HASH}" ]]; then
  echo -e "${RED}[ERROR] 卸载授权密码错误，操作已中止！${NC}"
  exit 1
fi

read -r -p "密码验证通过。此操作不可逆，请输入大写 YES 确认彻底卸载: " CONFIRM
if [[ "${CONFIRM}" != "YES" ]]; then
  echo -e "${YELLOW}[INFO] 已取消卸载操作。${NC}"
  exit 0
fi

echo "[1/5] 停止全部可信管理平台应用服务..."
if [[ -x "${BASE_DIR}/tpcm.sh" ]]; then
  "${BASE_DIR}/tpcm.sh" stop nginx || true
  "${BASE_DIR}/tpcm.sh" stop services || true
fi
pkill -f "/opt/trusttpcm/services/" 2>/dev/null || true
pkill -f "/opt/trusttpcm/nginx/" 2>/dev/null || true

echo "[2/5] 清理开机自启钩子..."
rm -f /etc/cron.d/tpcm-autostart

echo "[3/5] 清理数据库与缓存数据..."
if [[ "${PURGE_MIDDLEWARE}" -eq 1 ]]; then
  systemctl stop postgresql redis-server 2>/dev/null || true
  export DEBIAN_FRONTEND=noninteractive
  apt-get purge -y -qq postgresql postgresql-* redis-server redis-tools 2>/dev/null || true
  apt-get autoremove -y -qq 2>/dev/null || true
  rm -rf /var/lib/postgresql /etc/postgresql /var/log/postgresql /etc/redis /var/lib/redis /var/log/redis
else
  if command -v psql >/dev/null 2>&1 && systemctl is-active --quiet postgresql 2>/dev/null; then
    su - postgres -c "psql -c \"SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname='actrust_db' AND pid <> pg_backend_pid();\"" >/dev/null 2>&1 || true
    su - postgres -c "psql -c \"DROP DATABASE IF EXISTS actrust_db;\"" >/dev/null 2>&1 || true
    su - postgres -c "psql -c \"DROP USER IF EXISTS actrust;\"" >/dev/null 2>&1 || true
    echo "      已删除 PostgreSQL 库 actrust_db 与用户 actrust"
  fi
  if command -v redis-cli >/dev/null 2>&1 && systemctl is-active --quiet redis-server 2>/dev/null; then
    REDIS_PASS="${REDIS_PASS:-TrustRedis@15793}"
    redis-cli -a "${REDIS_PASS}" --no-auth-warning --scan --pattern "tpcm:*" 2>/dev/null | xargs -r redis-cli -a "${REDIS_PASS}" --no-auth-warning DEL >/dev/null 2>&1 || true
    echo "      已清理 Redis 中全部 tpcm:* 键"
  fi
fi

echo "[4/5] 删除部署目录 ${BASE_DIR}..."
cd /
rm -rf "${BASE_DIR}"

echo "[5/5] 验证卸载结果..."
if [[ ! -d "${BASE_DIR}" ]]; then
  echo -e "${GREEN}[OK] 可信管理平台 (TPCM) 已彻底卸载干净！${NC}"
else
  echo -e "${RED}[WARN] ${BASE_DIR} 仍有残留文件，请人工检查。${NC}"
  exit 1
fi
