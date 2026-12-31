#!/usr/bin/env bash
# ============================================================================
# 研发升级包一键打包脚本 (upgrade/build-upgrade-package.sh)
# 产物统一输出到：upgrade/packages/
#
# 用法示例：
#   ./upgrade/build-upgrade-package.sh --version 1.0.1.0 --notes "功能优化与安全加固" --all
#   ./upgrade/build-upgrade-package.sh --version 1.0.1.1 --notes "仅修复前端样式" --frontend
#   ./upgrade/build-upgrade-package.sh --version 1.1.0.0 --notes "新增业务表" --backend --sql /tmp/v1.1.0.0.sql
# ============================================================================
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="${ROOT_DIR}/upgrade/packages"
VERSION=""
NOTES="常规版本升级"
INCLUDE_BACKEND=0
INCLUDE_FRONTEND=0
SQL_FILE=""

sha256_file() {
  local target="$1"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "${target}" | awk '{print $1}'
  else
    shasum -a 256 "${target}" | awk '{print $1}'
  fi
}

json_escape() {
  printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' | awk '{
    if (NR > 1) printf "\\n";
    sub(/\r$/, "");
    printf "%s", $0
  }'
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --version)  VERSION="${2:-}"; shift 2 ;;
    --notes)    NOTES="${2:-}"; shift 2 ;;
    --backend)  INCLUDE_BACKEND=1; shift ;;
    --frontend) INCLUDE_FRONTEND=1; shift ;;
    --all)      INCLUDE_BACKEND=1; INCLUDE_FRONTEND=1; shift ;;
    --sql)      SQL_FILE="${2:-}"; shift 2 ;;
    -h|--help)
      echo "用法: $0 --version <版本号> [--notes <变更说明>] [--all | --backend | --frontend] [--sql <增量SQL路径>]"
      exit 0
      ;;
    *) echo "未知参数: $1"; exit 1 ;;
  esac
done

if [[ -z "${VERSION}" ]]; then
  echo "[ERROR] 必须指定版本号，例如: --version 1.0.1.0"
  exit 1
fi

if [[ ! "${VERSION}" =~ ^[0-9A-Za-z._-]{1,64}$ ]]; then
  echo "[ERROR] 非法版本号 [${VERSION}]，仅支持字母、数字、点、下划线与连字符"
  exit 1
fi

if [[ "${INCLUDE_BACKEND}" -eq 0 && "${INCLUDE_FRONTEND}" -eq 0 && -z "${SQL_FILE}" ]]; then
  INCLUDE_BACKEND=1
  INCLUDE_FRONTEND=1
fi

mkdir -p "${OUT_DIR}"
STAGE_DIR="$(mktemp -d)"
trap 'rm -rf "${STAGE_DIR}"' EXIT

if [[ "${INCLUDE_BACKEND}" -eq 1 ]]; then
  JAR_SRC="${ROOT_DIR}/tpcm-backend/tpcm-admin/target/tpcm-admin.jar"
  if [[ ! -f "${JAR_SRC}" ]]; then
    echo "[ERROR] 未找到后端 JAR: ${JAR_SRC}，请先在 tpcm-backend 目录执行 mvn package"
    exit 1
  fi
  mkdir -p "${STAGE_DIR}/backend"
  cp "${JAR_SRC}" "${STAGE_DIR}/backend/tpcm-admin.jar"
  echo "[INFO] 已收集后端产物: backend/tpcm-admin.jar"
fi

if [[ "${INCLUDE_FRONTEND}" -eq 1 ]]; then
  DIST_SRC="${ROOT_DIR}/tpcm-frontend/dist"
  if [[ ! -f "${DIST_SRC}/index.html" ]]; then
    echo "[ERROR] 未找到前端构建产物: ${DIST_SRC}，请先在 tpcm-frontend 目录执行 pnpm run build"
    exit 1
  fi
  mkdir -p "${STAGE_DIR}/frontend"
  cp -R "${DIST_SRC}" "${STAGE_DIR}/frontend/dist"
  echo "[INFO] 已收集前端产物: frontend/dist/"
fi

if [[ -n "${SQL_FILE}" ]]; then
  if [[ ! -f "${SQL_FILE}" ]]; then
    echo "[ERROR] 指定的增量 SQL 文件不存在: ${SQL_FILE}"
    exit 1
  fi
  mkdir -p "${STAGE_DIR}/sql"
  cp "${SQL_FILE}" "${STAGE_DIR}/sql/upgrade.sql"
  echo "[INFO] 已收集增量 SQL: sql/upgrade.sql"
fi

BUILD_TIME="$(date '+%Y-%m-%d %H:%M:%S')"
ESCAPED_NOTES="$(json_escape "${NOTES}")"

FILES_JSON=""
FILE_COUNT=0
while IFS= read -r rel_path; do
  [[ -z "${rel_path}" ]] && continue
  file_hash="$(sha256_file "${STAGE_DIR}/${rel_path}")"
  escaped_path="$(json_escape "${rel_path}")"
  if [[ "${FILE_COUNT}" -gt 0 ]]; then
    FILES_JSON+=$',\n'
  fi
  FILES_JSON+="    \"${escaped_path}\": \"${file_hash}\""
  FILE_COUNT=$((FILE_COUNT + 1))
done < <(cd "${STAGE_DIR}" && find . -type f ! -name 'manifest.json' | sed 's|^\./||' | LC_ALL=C sort)

if [[ "${FILE_COUNT}" -eq 0 ]]; then
  echo "[ERROR] 暂存目录内未收集到任何升级产物文件"
  exit 1
fi

cat > "${STAGE_DIR}/manifest.json" <<EOF
{
  "version": "${VERSION}",
  "releaseNotes": "${ESCAPED_NOTES}",
  "buildTime": "${BUILD_TIME}",
  "checksumAlg": "SHA-256",
  "files": {
${FILES_JSON}
  }
}
EOF
echo "[INFO] 已生成 manifest.json 逐文件 SHA-256 校验清单（共 ${FILE_COUNT} 个文件）"

PKG_FILE="${OUT_DIR}/tpcm-upgrade-${VERSION}.tar.gz"
COPYFILE_DISABLE=1 tar -czf "${PKG_FILE}" -C "${STAGE_DIR}" .

SHA256="$(sha256_file "${PKG_FILE}")"
echo "${SHA256}  tpcm-upgrade-${VERSION}.tar.gz" > "${PKG_FILE}.sha256.txt"

echo "============================================================"
echo "  升级包打包完成！"
echo "  输出目录 : ${OUT_DIR}"
echo "  升级包   : ${PKG_FILE}"
echo "  清单文件 : ${FILE_COUNT} 个产物文件已内嵌 SHA-256"
echo "  整包SHA  : ${SHA256}"
echo "============================================================"
