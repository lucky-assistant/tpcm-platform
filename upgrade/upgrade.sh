#!/usr/bin/env bash
# ============================================================================
# 服务端受控升级与回滚脚本 (/opt/trusttpcm/scripts/upgrade.sh)
# 支持入口：
#   apply           <recordId> <packagePath> <backupDir> <targetVersion>   (Web 后台触发)
#   rollback        <recordId> <backupDir> <previousVersion>               (Web 后台触发)
#   manual-apply    <packagePath>                                          (SSH 手动应急升级)
#   manual-rollback                                                        (SSH 手动应急回退)
# ============================================================================
set -euo pipefail

MODE="${1:-}"
RECORD_ID="${2:-}"
BASE_DIR="/opt/trusttpcm"
SVC_DIR="${BASE_DIR}/services/tpcm-admin"
UPGRADE_DIR="${BASE_DIR}/data/upgrades"
BACKUP_ROOT="${BASE_DIR}/data/backups"
RESULT_FILE="${UPGRADE_DIR}/.last_result"
LOG_FILE="${UPGRADE_DIR}/upgrade_${RECORD_ID}.log"

# 环境变量优先，未传时回退内置默认值
PG_HOST="${PG_HOST:-127.0.0.1}"
PG_PORT="${PG_PORT:-5432}"
PG_USER="${PG_USER:-actrust}"
PG_DB="${PG_DB:-actrust_db}"
PG_PASS="${PG_PASS:-TrustDB@15793}"
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-180}"
MIN_FREE_MB="${MIN_FREE_MB:-500}"

WORK_DIR=""
RESULT_WRITTEN=0

mkdir -p "${UPGRADE_DIR}" "${BACKUP_ROOT}"
if [[ "${MODE}" == "apply" || "${MODE}" == "rollback" ]]; then
  exec >> "${LOG_FILE}" 2>&1
fi

log() { echo "[$(date '+%Y-%m-%d %H:%M:%S')] $*"; }

json_escape() {
  printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' | awk '{
    if (NR > 1) printf "\\n";
    sub(/\r$/, "");
    printf "%s", $0
  }'
}

write_result() {
  local status="$1"
  local version="$2"
  local msg="$3"
  local escaped_msg escaped_ver tmp_file
  escaped_msg="$(json_escape "${msg}")"
  escaped_ver="$(json_escape "${version}")"
  tmp_file="${RESULT_FILE}.tmp.$$"
  cat > "${tmp_file}" <<EOF
{"recordId":${RECORD_ID},"status":"${status}","version":"${escaped_ver}","message":"${escaped_msg}"}
EOF
  # 原子替换，防止 Java 端读到半截 JSON
  mv -f "${tmp_file}" "${RESULT_FILE}"
  RESULT_WRITTEN=1
}

cleanup_and_finalize() {
  local rc=$?
  if [[ -n "${WORK_DIR}" && -d "${WORK_DIR}" ]]; then
    rm -rf "${WORK_DIR}"
  fi
  if [[ "${rc}" -ne 0 && "${RESULT_WRITTEN}" -eq 0 ]]; then
    if [[ "${MODE}" == "apply" ]]; then
      log "ERROR: 升级脚本异常退出 (exit=${rc})，写入兜底 FAILED 状态"
      write_result "FAILED" "" "升级脚本异常退出 (exit=${rc})，请查看日志排查"
    elif [[ "${MODE}" == "rollback" ]]; then
      log "ERROR: 回退脚本异常退出 (exit=${rc})，写入兜底 ROLLBACK_FAILED 状态"
      write_result "ROLLBACK_FAILED" "" "回退脚本异常退出 (exit=${rc})，请查看日志排查"
    fi
  fi
}

trap cleanup_and_finalize EXIT

check_disk_space() {
  local avail_mb
  avail_mb="$(df -Pm "${BASE_DIR}" | awk 'NR==2 {print $4}')"
  if [[ -n "${avail_mb}" && "${avail_mb}" -lt "${MIN_FREE_MB}" ]]; then
    log "ERROR: ${BASE_DIR} 剩余磁盘空间仅 ${avail_mb}MB，低于安全阈值 ${MIN_FREE_MB}MB，已拒绝升级！"
    return 1
  fi
  log "磁盘空间预检通过：${BASE_DIR} 当前可用 ${avail_mb}MB (阈值 ${MIN_FREE_MB}MB)"
  return 0
}

extract_package() {
  local pkg="$1"
  local dest="$2"
  if [[ "${pkg}" == *.zip ]]; then
    if ! command -v unzip >/dev/null 2>&1; then
      log "ERROR: 系统未安装 unzip 工具，无法解压 .zip 升级包"
      return 1
    fi
    unzip -qo "${pkg}" -d "${dest}"
  else
    tar -xzf "${pkg}" -C "${dest}"
  fi
}

is_safe_version() {
  local ver="$1"
  [[ -n "${ver}" && "${ver}" =~ ^[0-9A-Za-z._-]{1,64}$ ]]
}

wait_health() {
  local url="${1:-http://127.0.0.1:9919/tpcm/health/ping}"
  local pid_file="${2:-${SVC_DIR}/service.pid}"
  log "开始健康探活 ${url}（最长上限 ${HEALTH_TIMEOUT} 秒，启动成功立即返回，进程崩溃快速失败）..."
  for i in $(seq 1 "${HEALTH_TIMEOUT}"); do
    if curl -fsS --connect-timeout 2 "${url}" >/dev/null 2>&1; then
      log "健康探活通过（耗时 ${i} 秒）！"
      return 0
    fi
    if [[ "${i}" -ge 5 ]]; then
      local pid=""
      [[ -f "${pid_file}" ]] && pid="$(cat "${pid_file}" 2>/dev/null || true)"
      if [[ -z "${pid}" ]] || ! kill -0 "${pid}" 2>/dev/null; then
        log "ERROR: 检测到后端进程已异常退出（第 ${i} 秒），立即触发快速回滚！"
        return 1
      fi
    fi
    sleep 1
  done
  log "ERROR: ${HEALTH_TIMEOUT} 秒内健康探活未通过！"
  return 1
}

restore_backup() {
  local bdir="$1"
  log "正在从备份目录还原产物: ${bdir}"
  "${BASE_DIR}/tpcm.sh" stop tpcm-admin || true
  if [[ -f "${bdir}/tpcm-admin.jar" ]]; then
    cp -f "${bdir}/tpcm-admin.jar" "${SVC_DIR}/tpcm-admin.jar"
  fi
  if [[ -d "${bdir}/dist" ]]; then
    rm -rf "${BASE_DIR}/frontend/dist"
    cp -a "${bdir}/dist" "${BASE_DIR}/frontend/dist"
  fi
  "${BASE_DIR}/tpcm.sh" start tpcm-admin || true
  "${BASE_DIR}/tpcm.sh" reload nginx || "${BASE_DIR}/tpcm.sh" restart nginx || true
}

cleanup_old_backups_except() {
  local keep_dir="$1"
  if [[ -d "${BACKUP_ROOT}" ]]; then
    for d in "${BACKUP_ROOT}"/upg_*; do
      [[ -e "$d" ]] || continue
      if [[ "$d" != "${keep_dir}" ]]; then
        rm -rf "$d"
        log "已清理历史过期备份目录: $d"
      fi
    done
  fi
}

if [[ "${MODE}" == "apply" ]]; then
  PKG_PATH="${3:-}"
  BACKUP_DIR="${4:-}"
  TARGET_VERSION="${5:-}"

  log "==================== 开始执行升级 (Record=${RECORD_ID}, Target=V${TARGET_VERSION}) ===================="
  sleep 2

  if ! check_disk_space; then
    write_result "FAILED" "" "磁盘剩余空间不足 ${MIN_FREE_MB}MB，升级已中止"
    exit 1
  fi

  WORK_DIR="$(mktemp -d)"

  log "[1/6] 解压升级包至临时目录: ${WORK_DIR}"
  if ! extract_package "${PKG_PATH}" "${WORK_DIR}"; then
    write_result "FAILED" "" "解压升级包失败，请检查包文件完整性或 unzip 环境"
    exit 1
  fi

  SQL_PATH="$(find "${WORK_DIR}" -maxdepth 3 -path "*/sql/upgrade.sql" -type f | head -n 1 || true)"

  log "[2/6] 提前停止 tpcm-admin 后端服务，防止备份与数据库变更期间并发写入..."
  "${BASE_DIR}/tpcm.sh" stop tpcm-admin || true

  log "[3/6] 创建旧版本备份快照: ${BACKUP_DIR}"
  mkdir -p "${BACKUP_DIR}"
  if [[ -f "${SVC_DIR}/tpcm-admin.jar" ]]; then
    cp -f "${SVC_DIR}/tpcm-admin.jar" "${BACKUP_DIR}/tpcm-admin.jar"
  fi
  if [[ -d "${BASE_DIR}/frontend/dist" ]]; then
    rm -rf "${BACKUP_DIR}/dist"
    cp -a "${BASE_DIR}/frontend/dist" "${BACKUP_DIR}/dist"
  fi

  # 仅在含增量 SQL 时强制执行 pg_dump，且备份失败直接中止升级以防无法回溯数据
  if [[ -n "${SQL_PATH}" ]]; then
    if ! command -v pg_dump >/dev/null 2>&1; then
      log "ERROR: 升级包包含增量 SQL，但系统未找到 pg_dump，无法完成数据库备份，已中止升级"
      rm -rf "${BACKUP_DIR}"
      "${BASE_DIR}/tpcm.sh" start tpcm-admin || true
      write_result "FAILED" "" "升级包包含增量 SQL，但系统缺失 pg_dump 工具，已中止升级并恢复旧版服务"
      exit 1
    fi
    log "检测到增量 SQL，正在执行数据库变更前全量备份..."
    if ! PGPASSWORD="${PG_PASS}" pg_dump -h "${PG_HOST}" -p "${PG_PORT}" -U "${PG_USER}" -d "${PG_DB}" > "${BACKUP_DIR}/db_backup.sql"; then
      log "ERROR: pg_dump 数据库备份失败，已中止升级并恢复旧版服务"
      rm -rf "${BACKUP_DIR}"
      "${BASE_DIR}/tpcm.sh" start tpcm-admin || true
      write_result "FAILED" "" "执行增量 SQL 前 pg_dump 备份失败，已中止升级并恢复旧版服务"
      exit 1
    fi
    log "数据库备份完成: ${BACKUP_DIR}/db_backup.sql"
  fi

  if [[ -n "${SQL_PATH}" ]]; then
    log "[4/6] 检测到增量 SQL，以单事务 (-1) 模式原子执行: ${SQL_PATH}"
    if ! PGPASSWORD="${PG_PASS}" psql -h "${PG_HOST}" -p "${PG_PORT}" -U "${PG_USER}" -d "${PG_DB}" -1 -v ON_ERROR_STOP=1 -f "${SQL_PATH}"; then
      log "ERROR: 增量 SQL 执行失败（单事务已整体回滚），恢复启动旧版后端并清理本次备份"
      rm -rf "${BACKUP_DIR}"
      "${BASE_DIR}/tpcm.sh" start tpcm-admin || true
      write_result "FAILED" "" "增量 SQL 执行失败（已事务回滚），已恢复旧版服务"
      exit 1
    fi
    log "增量 SQL 原子执行成功！"
  else
    log "[4/6] 升级包不含增量 SQL，跳过数据库备份与变更"
  fi

  log "[5/6] 替换前后端升级产物并启动服务..."
  JAR_PATH="$(find "${WORK_DIR}" -maxdepth 3 -path "*/backend/tpcm-admin.jar" -type f | head -n 1 || true)"
  DIST_PATH="$(find "${WORK_DIR}" -maxdepth 3 -path "*/frontend/dist" -type d | head -n 1 || true)"

  if [[ -n "${DIST_PATH}" ]]; then
    rm -rf "${BASE_DIR}/frontend/dist"
    cp -a "${DIST_PATH}" "${BASE_DIR}/frontend/dist"
    log "已替换前端静态资源: ${BASE_DIR}/frontend/dist"
  fi

  if [[ -n "${JAR_PATH}" ]]; then
    cp -f "${JAR_PATH}" "${SVC_DIR}/tpcm-admin.jar"
    log "已替换后端 JAR: ${SVC_DIR}/tpcm-admin.jar"
  fi

  "${BASE_DIR}/tpcm.sh" start tpcm-admin || true
  "${BASE_DIR}/tpcm.sh" reload nginx || "${BASE_DIR}/tpcm.sh" restart nginx || true

  log "[6/6] 验证新版本健康状态..."
  if wait_health; then
    rm -f "${PKG_PATH}" && log "已自动清理已消费的升级包文件: ${PKG_PATH}"
    cleanup_old_backups_except "${BACKUP_DIR}"
    log "==================== 升级成功！当前版本已切换至 V${TARGET_VERSION} ===================="
    write_result "SUCCESS" "${TARGET_VERSION}" "升级成功并健康探活通过（已清理升级包与临时文件）"
    exit 0
  else
    log "新版本启动异常，触发自动回滚！"
    restore_backup "${BACKUP_DIR}"
    wait_health || true
    rm -f "${PKG_PATH}" && log "已清理异常升级包文件: ${PKG_PATH}"
    rm -rf "${BACKUP_DIR}" && log "已清理本次临时备份目录: ${BACKUP_DIR}"
    write_result "AUTO_ROLLED_BACK" "" "新版本健康探活失败，已自动回滚至升级前版本"
    exit 1
  fi

elif [[ "${MODE}" == "rollback" ]]; then
  BACKUP_DIR="${3:-}"
  PREV_VERSION="${4:-}"

  log "==================== 开始执行回退上一版 (Record=${RECORD_ID}, Prev=V${PREV_VERSION}) ===================="
  sleep 2

  if [[ ! -d "${BACKUP_DIR}" ]]; then
    log "ERROR: 备份目录不存在: ${BACKUP_DIR}"
    write_result "ROLLBACK_FAILED" "" "备份目录不存在，回退中止"
    exit 1
  fi

  restore_backup "${BACKUP_DIR}"
  if wait_health; then
    rm -rf "${BACKUP_DIR}" && log "回退完成，已清理备份快照目录: ${BACKUP_DIR}"
    log "==================== 回退成功！已恢复至 V${PREV_VERSION} ===================="
    write_result "ROLLED_BACK" "${PREV_VERSION}" "已成功回退至上一版本 V${PREV_VERSION} 并清理备份快照"
    exit 0
  else
    # 回退探活失败时保留备份快照目录，便于人工排查或再次点击重试回退
    log "ERROR: 回退后服务健康探活失败，已保留备份快照 ${BACKUP_DIR}，请人工检查日志或重试回退"
    write_result "ROLLBACK_FAILED" "" "回退后服务健康探活失败，已保留备份快照以便重试"
    exit 1
  fi

elif [[ "${MODE}" == "manual-apply" ]]; then
  PKG_PATH="${2:-}"
  if [[ -z "${PKG_PATH}" || ! -f "${PKG_PATH}" ]]; then
    echo "用法: $0 manual-apply <升级包绝对路径.tar.gz|.zip>"
    exit 1
  fi

  check_disk_space || exit 1

  BACKUP_DIR="${BACKUP_ROOT}/manual_latest"
  WORK_DIR="$(mktemp -d)"

  log "==================== [SSH 手动升级] 开始解压: ${PKG_PATH} ===================="
  extract_package "${PKG_PATH}" "${WORK_DIR}"

  MANIFEST_PATH="$(find "${WORK_DIR}" -maxdepth 3 -name "manifest.json" -type f | head -n 1 || true)"
  TARGET_VERSION=""
  if [[ -n "${MANIFEST_PATH}" ]]; then
    TARGET_VERSION="$(sed -n 's/.*"version"[[:space:]]*:[[:space:]]*"\([^"]*\)".*/\1/p' "${MANIFEST_PATH}" | head -n 1)"
  fi
  if [[ -n "${TARGET_VERSION}" ]] && ! is_safe_version "${TARGET_VERSION}"; then
    log "ERROR: manifest.json 中版本号非法: ${TARGET_VERSION}"
    exit 1
  fi
  PREV_VERSION="$(PGPASSWORD="${PG_PASS}" psql -h "${PG_HOST}" -p "${PG_PORT}" -U "${PG_USER}" -d "${PG_DB}" -tAc "SELECT config_value FROM sys_config WHERE config_key='system.app.version';" 2>/dev/null || echo "1.0.0.0")"
  PREV_VERSION="$(printf '%s' "${PREV_VERSION}" | tr -d '[:space:]')"
  if ! is_safe_version "${PREV_VERSION}"; then
    PREV_VERSION="1.0.0.0"
  fi

  SQL_PATH="$(find "${WORK_DIR}" -maxdepth 3 -path "*/sql/upgrade.sql" -type f | head -n 1 || true)"

  "${BASE_DIR}/tpcm.sh" stop tpcm-admin || true

  log "创建备份快照 -> ${BACKUP_DIR} (当前版本 V${PREV_VERSION} -> 目标版本 V${TARGET_VERSION:-unknown})"
  rm -rf "${BACKUP_DIR}"
  mkdir -p "${BACKUP_DIR}"
  echo "${PREV_VERSION}" > "${BACKUP_DIR}/.prev_version"
  [[ -f "${SVC_DIR}/tpcm-admin.jar" ]] && cp -f "${SVC_DIR}/tpcm-admin.jar" "${BACKUP_DIR}/tpcm-admin.jar"
  [[ -d "${BASE_DIR}/frontend/dist" ]] && cp -a "${BASE_DIR}/frontend/dist" "${BACKUP_DIR}/dist"

  if [[ -n "${SQL_PATH}" ]]; then
    if ! command -v pg_dump >/dev/null 2>&1; then
      log "ERROR: 升级包包含增量 SQL，但系统未找到 pg_dump，已中止升级"
      "${BASE_DIR}/tpcm.sh" start tpcm-admin || true
      exit 1
    fi
    if ! PGPASSWORD="${PG_PASS}" pg_dump -h "${PG_HOST}" -p "${PG_PORT}" -U "${PG_USER}" -d "${PG_DB}" > "${BACKUP_DIR}/db_backup.sql"; then
      log "ERROR: pg_dump 数据库备份失败，已中止升级"
      "${BASE_DIR}/tpcm.sh" start tpcm-admin || true
      exit 1
    fi
    log "以单事务 (-1) 模式执行增量 SQL: ${SQL_PATH}"
    if ! PGPASSWORD="${PG_PASS}" psql -h "${PG_HOST}" -p "${PG_PORT}" -U "${PG_USER}" -d "${PG_DB}" -1 -v ON_ERROR_STOP=1 -f "${SQL_PATH}"; then
      log "ERROR: 增量 SQL 执行失败（已回滚），恢复启动旧版后端"
      "${BASE_DIR}/tpcm.sh" start tpcm-admin || true
      exit 1
    fi
  fi

  JAR_PATH="$(find "${WORK_DIR}" -maxdepth 3 -path "*/backend/tpcm-admin.jar" -type f | head -n 1 || true)"
  DIST_PATH="$(find "${WORK_DIR}" -maxdepth 3 -path "*/frontend/dist" -type d | head -n 1 || true)"
  if [[ -n "${DIST_PATH}" ]]; then
    rm -rf "${BASE_DIR}/frontend/dist"
    cp -a "${DIST_PATH}" "${BASE_DIR}/frontend/dist"
  fi
  if [[ -n "${JAR_PATH}" ]]; then
    cp -f "${JAR_PATH}" "${SVC_DIR}/tpcm-admin.jar"
  fi
  "${BASE_DIR}/tpcm.sh" start tpcm-admin || true
  "${BASE_DIR}/tpcm.sh" reload nginx || "${BASE_DIR}/tpcm.sh" restart nginx || true

  if wait_health; then
    if [[ -n "${TARGET_VERSION}" ]]; then
      PGPASSWORD="${PG_PASS}" psql -h "${PG_HOST}" -p "${PG_PORT}" -U "${PG_USER}" -d "${PG_DB}" \
        -c "UPDATE sys_config SET config_value='${TARGET_VERSION}' WHERE config_key='system.app.version';" >/dev/null 2>&1 || true
    fi
    # SSH 手动升级后清零 Web 侧历史回退标记，防止管理员在界面误触发跨版本回退
    PGPASSWORD="${PG_PASS}" psql -h "${PG_HOST}" -p "${PG_PORT}" -U "${PG_USER}" -d "${PG_DB}" \
      -c "UPDATE sys_upgrade_record SET rollback_available=0 WHERE rollback_available=1;" >/dev/null 2>&1 || true
    log "==================== [SSH 手动升级] 成功！当前版本 V${TARGET_VERSION:-unknown} (备份位于 ${BACKUP_DIR}) ===================="
    exit 0
  else
    log "[SSH 手动升级] 新版本探活失败，自动回滚旧版！"
    restore_backup "${BACKUP_DIR}"
    wait_health || true
    rm -rf "${BACKUP_DIR}"
    exit 1
  fi

elif [[ "${MODE}" == "manual-rollback" ]]; then
  BACKUP_DIR="${BACKUP_ROOT}/manual_latest"
  if [[ ! -d "${BACKUP_DIR}" ]]; then
    echo "[ERROR] 未找到手动升级备份快照: ${BACKUP_DIR}"
    exit 1
  fi
  PREV_VERSION="$(cat "${BACKUP_DIR}/.prev_version" 2>/dev/null || echo "1.0.0.0")"
  PREV_VERSION="$(printf '%s' "${PREV_VERSION}" | tr -d '[:space:]')"
  if ! is_safe_version "${PREV_VERSION}"; then
    PREV_VERSION="1.0.0.0"
  fi
  restore_backup "${BACKUP_DIR}"
  if wait_health; then
    PGPASSWORD="${PG_PASS}" psql -h "${PG_HOST}" -p "${PG_PORT}" -U "${PG_USER}" -d "${PG_DB}" \
      -c "UPDATE sys_config SET config_value='${PREV_VERSION}' WHERE config_key='system.app.version';" >/dev/null 2>&1 || true
    rm -rf "${BACKUP_DIR}"
    log "==================== [SSH 手动回退] 成功恢复至 V${PREV_VERSION}，已清理备份快照 ===================="
    exit 0
  else
    log "[ERROR] 回退后服务健康探活失败，已保留备份快照 ${BACKUP_DIR}，请检查后端日志"
    exit 1
  fi
else
  echo "用法: $0 {apply|rollback|manual-apply|manual-rollback} ..."
  exit 1
fi
