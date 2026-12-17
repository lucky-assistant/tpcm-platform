#!/usr/bin/env bash
# ============================================================================
# 通用后端微服务启停脚本
# 部署路径：/opt/trusttpcm/services/<service-name>/service.sh
# 特性：
#   1. 自动读取同目录 service.env，支持多服务独立目录零改造复用；
#   2. 强制使用 /opt/trusttpcm/jdk（指向宿主机 trustjdk），零多 JDK 冲突；
#   3. 统一 PID 管理、优雅停服与健康探活。
# 用法：./service.sh {start|stop|restart|status|logs}
# ============================================================================
set -euo pipefail

SERVICE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BASE_DIR="${TPCM_BASE_DIR:-/opt/trusttpcm}"

# 默认值（可由同目录 service.env 覆盖）
SERVICE_NAME="$(basename "${SERVICE_DIR}")"
JAR_NAME="${SERVICE_NAME}.jar"
SERVER_PORT="9919"
SPRING_PROFILES="prod"
LOG_CONSOLE_LEVEL="OFF"
JVM_OPTS="-Xms512m -Xmx1024m -XX:+UseG1GC"
HEALTH_URL="http://127.0.0.1:${SERVER_PORT}/tpcm/health/ping"
HEALTH_TIMEOUT="60"

if [[ -f "${SERVICE_DIR}/service.env" ]]; then
  # shellcheck disable=SC1091
  source "${SERVICE_DIR}/service.env"
fi

JAVA_HOME="${BASE_DIR}/jdk"
JAVA_BIN="${JAVA_HOME}/bin/java"
SERVICE_JAR="${SERVICE_DIR}/${JAR_NAME}"
PID_FILE="${SERVICE_DIR}/service.pid"
LOG_DIR="${SERVICE_DIR}/logs"
CONSOLE_LOG="${LOG_DIR}/console.log"

GREEN='\033[0;32m'
RED='\033[0;31m'
YELLOW='\033[1;33m'
NC='\033[0m'

info()  { echo -e "${GREEN}[${SERVICE_NAME}]${NC} $*"; }
warn()  { echo -e "${YELLOW}[${SERVICE_NAME}]${NC} $*"; }
error() { echo -e "${RED}[${SERVICE_NAME}]${NC} $*"; }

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

wait_health() {
  if [[ -z "${HEALTH_URL}" ]]; then
    return 0
  fi
  info "等待健康检查 ${HEALTH_URL} 就绪..."
  for i in $(seq 1 "${HEALTH_TIMEOUT}"); do
    if curl -fsS --connect-timeout 2 "${HEALTH_URL}" >/dev/null 2>&1; then
      info "服务已就绪（耗时 ${i} 秒）！"
      return 0
    fi
    if [[ "${i}" -ge 5 ]] && ! is_running; then
      error "服务进程已异常退出，请查看日志: tail -n 100 ${CONSOLE_LOG}"
      return 1
    fi
    sleep 1
  done
  warn "${HEALTH_TIMEOUT} 秒内未返回健康检查，请查看日志: $0 logs"
  return 1
}

do_start() {
  if is_running; then
    info "已在运行中 (PID=$(cat "${PID_FILE}"))"
    return 0
  fi
  if [[ ! -x "${JAVA_BIN}" ]]; then
    error "未找到专属 trustjdk: ${JAVA_BIN}"
    exit 1
  fi
  if [[ ! -f "${SERVICE_JAR}" ]]; then
    error "未找到服务 JAR: ${SERVICE_JAR}"
    exit 1
  fi
  mkdir -p "${LOG_DIR}" "${BASE_DIR}/data/uploads" "${BASE_DIR}/data/upgrades" "${BASE_DIR}/data/backups" "${BASE_DIR}/data/temp"
  info "使用 ${JAVA_BIN} 启动 ${SERVICE_NAME} (端口 ${SERVER_PORT})..."
  cd "${SERVICE_DIR}"
  JAVA_HOME="${JAVA_HOME}" nohup "${JAVA_BIN}" \
    ${JVM_OPTS} \
    -Dfile.encoding=UTF-8 \
    -Duser.timezone=Asia/Shanghai \
    -DLOG_PATH="${LOG_DIR}" \
    -DLOG_CONSOLE_LEVEL="${LOG_CONSOLE_LEVEL}" \
    -jar "${SERVICE_JAR}" \
    --spring.profiles.active="${SPRING_PROFILES}" \
    --spring.config.additional-location="optional:file:${SERVICE_DIR}/config/" \
    >> "${CONSOLE_LOG}" 2>&1 &
  echo $! > "${PID_FILE}"
  info "进程已拉起 (PID=$(cat "${PID_FILE}"))"
  wait_health || true
}

do_stop() {
  if ! is_running; then
    rm -f "${PID_FILE}"
    info "未在运行"
    return 0
  fi
  local pid
  pid="$(cat "${PID_FILE}")"
  info "正在优雅停止 (PID=${pid})..."
  kill -15 "${pid}" 2>/dev/null || true
  for _ in $(seq 1 25); do
    if ! kill -0 "${pid}" 2>/dev/null; then
      rm -f "${PID_FILE}"
      info "已停止"
      return 0
    fi
    sleep 1
  done
  warn "优雅停服超时，强制结束 (PID=${pid})..."
  kill -9 "${pid}" 2>/dev/null || true
  rm -f "${PID_FILE}"
}

do_status() {
  if is_running; then
    echo -e "  ${GREEN}●${NC} Service ${SERVICE_NAME} (${SERVER_PORT}): ${GREEN}running (PID=$(cat "${PID_FILE}"))${NC}"
  else
    echo -e "  ${RED}●${NC} Service ${SERVICE_NAME} (${SERVER_PORT}): ${RED}stopped${NC}"
  fi
}

do_logs() {
  mkdir -p "${LOG_DIR}"
  touch "${LOG_DIR}/app-info.log" "${CONSOLE_LOG}"
  tail -n 100 -f "${LOG_DIR}/app-info.log" "${CONSOLE_LOG}"
}

case "${1:-status}" in
  start)   do_start ;;
  stop)    do_stop ;;
  restart) do_stop; do_start ;;
  status)  do_status ;;
  logs)    do_logs ;;
  *)       echo "用法: $0 {start|stop|restart|status|logs}"; exit 1 ;;
esac
