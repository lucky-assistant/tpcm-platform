#!/usr/bin/env bash
# 应用层运维总控脚本 (/opt/trusttpcm/tpcm.sh)
# 管理 /opt/trusttpcm/services/* 后端服务、Nginx 及开机自启（PostgreSQL / Redis 由 systemd 管理）
# 用法：tpcm.sh {start|stop|restart|reload|status|boot|enable-autostart|disable-autostart} [all|services|<服务名>|nginx]
set -euo pipefail

BASE_DIR="/opt/trusttpcm"
SERVICES_ROOT="${BASE_DIR}/services"
NGINX_SCRIPT="${BASE_DIR}/nginx/nginx.sh"
CRON_FILE="/etc/cron.d/tpcm-autostart"

ACTION="${1:-status}"
TARGET="${2:-all}"

info()  { echo "[TPCM] $*"; }
error() { echo "[TPCM] ERROR: $*" >&2; }

wait_port() {
  local name="$1" port="$2"
  for i in $(seq 1 60); do
    (echo >/dev/tcp/127.0.0.1/"${port}") >/dev/null 2>&1 && return 0
    sleep 1
  done
  info "WARN: ${name} (127.0.0.1:${port}) 60 秒内未就绪，继续启动应用"
}

run_services() {
  local op="$1" found=0
  for s in "${SERVICES_ROOT}"/*/service.sh; do
    [[ -x "${s}" ]] || continue
    found=1
    "${s}" "${op}"
  done
  [[ ${found} -eq 1 ]] || { error "未在 ${SERVICES_ROOT} 下发现可执行服务脚本"; return 1; }
}

run_target() {
  local op="$1" tgt="$2"
  case "${tgt}" in
    all)
      if [[ "${op}" == "stop" ]]; then
        "${NGINX_SCRIPT}" stop
        run_services stop
      elif [[ "${op}" == "restart" ]]; then
        "${NGINX_SCRIPT}" stop
        run_services stop
        run_services start
        "${NGINX_SCRIPT}" start
      else
        run_services start
        "${NGINX_SCRIPT}" start
      fi
      ;;
    services) run_services "${op}" ;;
    nginx)    "${NGINX_SCRIPT}" "${op}" ;;
    *)
      local s="${SERVICES_ROOT}/${tgt}/service.sh"
      [[ -x "${s}" ]] || { error "未找到服务 [${tgt}]: ${s}"; exit 1; }
      "${s}" "${op}"
      ;;
  esac
}

show_status() {
  echo "==================== 运行状态 ===================="
  echo "  PostgreSQL (5432, systemd): $(systemctl is-active postgresql 2>/dev/null || echo inactive)"
  echo "  Redis      (6379, systemd): $(systemctl is-active redis-server 2>/dev/null || echo inactive)"
  run_services status || true
  "${NGINX_SCRIPT}" status
  [[ -f "${CRON_FILE}" ]] && echo "  开机自启: 已开启 (${CRON_FILE})" || echo "  开机自启: 未开启"
  echo "=================================================="
}

case "${ACTION}" in
  start|stop|restart) run_target "${ACTION}" "${TARGET}" ;;
  reload)             "${NGINX_SCRIPT}" reload ;;
  status)             show_status ;;
  boot)
    info "[BOOT] $(date '+%F %T') 开始开机自启"
    systemctl start postgresql redis-server 2>/dev/null || true
    wait_port "PostgreSQL" 5432
    wait_port "Redis" 6379
    run_target start all
    info "[BOOT] $(date '+%F %T') 开机自启完成"
    ;;
  enable-autostart)
    mkdir -p "${BASE_DIR}/data/temp"
    systemctl enable postgresql redis-server >/dev/null 2>&1 || true
    systemctl enable --now cron >/dev/null 2>&1 || true
    cat > "${CRON_FILE}" <<EOF
SHELL=/bin/bash
PATH=/usr/local/sbin:/usr/local/bin:/sbin:/bin:/usr/sbin:/usr/bin
@reboot root ${BASE_DIR}/tpcm.sh boot >> ${BASE_DIR}/data/temp/autostart.log 2>&1
EOF
    chmod 644 "${CRON_FILE}"
    info "已开启开机自启 (${CRON_FILE})"
    ;;
  disable-autostart)
    rm -f "${CRON_FILE}"
    info "已关闭开机自启"
    ;;
  *)
    echo "用法: $0 {start|stop|restart|reload|status|boot|enable-autostart|disable-autostart} [all|services|<服务名>|nginx]"
    exit 1
    ;;
esac
