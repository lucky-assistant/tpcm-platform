#!/usr/bin/env bash
# ============================================================================
# 基础运行时组件（Nginx / TrustJDK）CLI 运维升级脚本
# 部署路径：/opt/trusttpcm/scripts/upgrade-runtime.sh
#
# 用法：
#   /opt/trusttpcm/scripts/upgrade-runtime.sh nginx /opt/trusttpcm/data/packages/nginx-1.26.4.tar.gz
#   /opt/trusttpcm/scripts/upgrade-runtime.sh jdk   /opt/trusttpcm/data/packages/trustjdk-new.tar.gz
# ============================================================================
set -euo pipefail

COMPONENT="${1:-}"
TARBALL="${2:-}"
BASE_DIR="/opt/trusttpcm"
TS="$(date '+%Y%m%d_%H%M%S')"

if [[ -z "${COMPONENT}" || -z "${TARBALL}" || ! -f "${TARBALL}" ]]; then
  echo "用法: $0 {nginx|jdk} <新版tar.gz绝对路径>"
  exit 1
fi

case "${COMPONENT}" in
  nginx)
    echo "[1/4] 备份旧版 Nginx 二进制 -> ${BASE_DIR}/data/backups/nginx.bak.${TS}"
    mkdir -p "${BASE_DIR}/data/backups"
    cp -L -f "${BASE_DIR}/nginx/sbin/nginx" "${BASE_DIR}/data/backups/nginx.bak.${TS}"

    WORK_DIR="$(mktemp -d)"
    trap 'rm -rf "${WORK_DIR}"' EXIT
    echo "[2/4] 解压并编译新版 Nginx (保留原有 conf/ 与 certs/)..."
    tar -xzf "${TARBALL}" -C "${WORK_DIR}"
    SRC_DIR="$(find "${WORK_DIR}" -mindepth 1 -maxdepth 1 -type d | head -n 1)"
    cd "${SRC_DIR}"
    ./configure \
      --prefix="${BASE_DIR}/nginx" \
      --with-http_ssl_module \
      --with-http_v2_module \
      --with-http_gzip_static_module \
      --with-http_stub_status_module >/dev/null
    make -j"$(nproc)" >/dev/null

    echo "[3/4] 替换 sbin/nginx 二进制并校验配置..."
    rm -f "${BASE_DIR}/nginx/sbin/nginx"
    cp -f "${SRC_DIR}/objs/nginx" "${BASE_DIR}/nginx/sbin/nginx"
    chmod +x "${BASE_DIR}/nginx/sbin/nginx"
    if ! "${BASE_DIR}/nginx/sbin/nginx" -p "${BASE_DIR}/nginx" -t -c "${BASE_DIR}/nginx/conf/nginx.conf"; then
      echo "[ERROR] 新版 Nginx 配置校验失败，自动还原旧二进制！"
      cp -f "${BASE_DIR}/data/backups/nginx.bak.${TS}" "${BASE_DIR}/nginx/sbin/nginx"
      exit 1
    fi

    echo "[4/4] 重启可信管理平台 Nginx..."
    "${BASE_DIR}/tpcm.sh" restart nginx
    "${BASE_DIR}/nginx/sbin/nginx" -v
    echo "Nginx 升级完成！"
    ;;

  jdk)
    BACKUP_JDK="${BASE_DIR}/data/backups/jdk.bak.${TS}"
    mkdir -p "${BASE_DIR}/data/backups"
    echo "[1/4] 停止全部后端微服务并备份旧 JDK 引用 -> ${BACKUP_JDK}"
    "${BASE_DIR}/tpcm.sh" stop services || true
    if [[ -L "${BASE_DIR}/jdk" ]]; then
      readlink -f "${BASE_DIR}/jdk" > "${BACKUP_JDK}.symlink"
      rm -f "${BASE_DIR}/jdk"
    elif [[ -d "${BASE_DIR}/jdk" ]]; then
      mv "${BASE_DIR}/jdk" "${BACKUP_JDK}"
    fi
    mkdir -p "${BASE_DIR}/jdk"

    echo "[2/4] 解压新版 JDK 至 ${BASE_DIR}/jdk ..."
    tar -xzf "${TARBALL}" -C "${BASE_DIR}/jdk" --strip-components=1
    "${BASE_DIR}/jdk/bin/java" -version

    echo "[3/4] 启动后端服务并进行健康探活..."
    "${BASE_DIR}/tpcm.sh" start services || true
    OK=0
    for i in $(seq 1 45); do
      if curl -fsS http://127.0.0.1:9919/tpcm/health/ping >/dev/null 2>&1; then
        OK=1
        break
      fi
      sleep 1
    done

    if [[ "${OK}" -eq 1 ]]; then
      echo "[4/4] JDK 升级成功，后端探活通过！"
    else
      echo "[ERROR] 新版 JDK 启动探活失败，正在自动回滚旧版 JDK..."
      "${BASE_DIR}/tpcm.sh" stop services || true
      rm -rf "${BASE_DIR}/jdk"
      if [[ -f "${BACKUP_JDK}.symlink" ]]; then
        ln -s "$(cat "${BACKUP_JDK}.symlink")" "${BASE_DIR}/jdk"
      elif [[ -d "${BACKUP_JDK}" ]]; then
        mv "${BACKUP_JDK}" "${BASE_DIR}/jdk"
      fi
      "${BASE_DIR}/tpcm.sh" start services || true
      exit 1
    fi
    ;;

  *)
    echo "未知组件: ${COMPONENT} (仅支持 nginx | jdk)"
    exit 1
    ;;
esac
