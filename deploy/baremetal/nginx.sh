#!/usr/bin/env bash
# ============================================================================
# Nginx 独立运维脚本 (/opt/trusttpcm/nginx/nginx.sh)
# 监听端口：HTTP 8755（自动 301 跳转 HTTPS 8891） / HTTPS 8891（单向 TLS）
# 用法：./nginx.sh {start|stop|restart|reload|status|logs}
# ============================================================================
set -euo pipefail

BASE_DIR="${TPCM_BASE_DIR:-/opt/trusttpcm}"
NGINX_DIR="${BASE_DIR}/nginx"
NGINX_BIN="${NGINX_DIR}/sbin/nginx"
NGINX_CONF="${NGINX_DIR}/conf/nginx.conf"
PID_FILE="${NGINX_DIR}/logs/nginx.pid"

GREEN='\033[0;32m'
RED='\033[0;31m'
NC='\033[0m'

info()  { echo -e "${GREEN}[NGINX]${NC} $*"; }
error() { echo -e "${RED}[NGINX]${NC} $*"; }

is_running() {
  if [[ -f "${PID_FILE}" ]]; then
    local pid
    pid="$(cat "${PID_FILE}" 2>/dev/null || true)"
    if [[ -n "${pid}" ]] && kill -0 "${pid}" 2>/dev/null; then
      return 0
    fi
  fi
  return 1
}

ensure_dirs() {
  mkdir -p "${NGINX_DIR}/logs" \
    "${BASE_DIR}/data/temp/nginx_client_body" \
    "${BASE_DIR}/data/temp/nginx_proxy" \
    "${BASE_DIR}/data/temp/nginx_fastcgi" \
    "${BASE_DIR}/data/temp/nginx_uwsgi" \
    "${BASE_DIR}/data/temp/nginx_scgi"
}

do_start() {
  if is_running; then
    info "已在运行中 (PID=$(cat "${PID_FILE}"))"
    return 0
  fi
  if [[ ! -x "${NGINX_BIN}" ]]; then
    error "未找到 Nginx 可执行文件: ${NGINX_BIN}"
    exit 1
  fi
  ensure_dirs
  "${NGINX_BIN}" -p "${NGINX_DIR}" -t -c "${NGINX_CONF}" >/dev/null
  ulimit -n 65535 2>/dev/null || true
  "${NGINX_BIN}" -p "${NGINX_DIR}" -c "${NGINX_CONF}"
  sleep 0.3
  info "已启动 (PID=$(cat "${PID_FILE}" 2>/dev/null || echo '?'))"
}

do_stop() {
  if ! is_running; then
    rm -f "${PID_FILE}"
    info "未在运行"
    return 0
  fi
  info "正在优雅停止..."
  "${NGINX_BIN}" -p "${NGINX_DIR}" -s quit -c "${NGINX_CONF}" 2>/dev/null || true
  for _ in $(seq 1 10); do
    if ! is_running; then
      rm -f "${PID_FILE}"
      info "已停止"
      return 0
    fi
    sleep 1
  done
  local pid
  pid="$(cat "${PID_FILE}" 2>/dev/null || true)"
  [[ -n "${pid}" ]] && kill -9 "${pid}" 2>/dev/null || true
  rm -f "${PID_FILE}"
}

do_reload() {
  if is_running; then
    ensure_dirs
    "${NGINX_BIN}" -p "${NGINX_DIR}" -t -c "${NGINX_CONF}" >/dev/null
    "${NGINX_BIN}" -p "${NGINX_DIR}" -s reload -c "${NGINX_CONF}"
    info "配置已平滑重载"
  else
    do_start
  fi
}

do_status() {
  if is_running; then
    echo -e "  ${GREEN}●${NC} Nginx (8755->8891): ${GREEN}running (PID=$(cat "${PID_FILE}"))${NC}"
  else
    echo -e "  ${RED}●${NC} Nginx (8755->8891): ${RED}stopped${NC}"
  fi
}

do_logs() {
  mkdir -p "${NGINX_DIR}/logs"
  touch "${NGINX_DIR}/logs/access.log" "${NGINX_DIR}/logs/error.log"
  tail -n 100 -f "${NGINX_DIR}/logs/access.log" "${NGINX_DIR}/logs/error.log"
}

case "${1:-status}" in
  start)   do_start ;;
  stop)    do_stop ;;
  restart) do_stop; do_start ;;
  reload)  do_reload ;;
  status)  do_status ;;
  logs)    do_logs ;;
  *)       echo "用法: $0 {start|stop|restart|reload|status|logs}"; exit 1 ;;
esac
