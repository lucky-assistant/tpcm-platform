#!/usr/bin/env bash
# ============================================================================
# Nginx 单向 HTTPS 自签名 RSA 证书一键生成脚本
# 生成产物（仅用于 Nginx 8891 前端单向 HTTPS，与后端 Netty 证书信任域隔离）：
#   - server.key : 2048 位 RSA 私钥文件（无口令保护，权限 600）
#   - server.crt : X.509 v3 SAN 自签名证书（权限 644）
#
# 用法：
#   ./generate_cert.sh [输出目录] [有效期天数(默认3650=10年)] [CN/IP(默认127.0.0.1)]
# 示例：
#   ./generate_cert.sh /opt/trusttpcm/nginx/conf/certs 10950 127.0.0.1   # 生成 30 年有效期证书
#   CERT_O=ACJS_CA CERT_OU=ACJS CERT_DAYS=10950 ./generate_cert.sh       # 支持环境变量覆盖
# ============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT_DIR="${1:-${SCRIPT_DIR}}"
CERT_DAYS="${2:-${CERT_DAYS:-3650}}"
CERT_IP="${3:-${CERT_IP:-127.0.0.1}}"
CERT_C="${CERT_C:-CN}"
CERT_ST="${CERT_ST:-Beijing}"
CERT_L="${CERT_L:-Beijing}"
CERT_O="${CERT_O:-ACJS_CA}"
CERT_OU="${CERT_OU:-ACJS}"
CERT_CN="${CERT_CN:-${CERT_IP}}"

SAN_LIST="IP:127.0.0.1,DNS:localhost,DNS:tpcm.local"
if [[ "${CERT_IP}" != "127.0.0.1" ]]; then
  SAN_LIST="IP:${CERT_IP},${SAN_LIST}"
fi

mkdir -p "${OUT_DIR}"

echo "[1/2] 正在使用 OpenSSL 生成 Nginx 单向 HTTPS RSA 2048 证书 (O=${CERT_O}, OU=${CERT_OU}, CN=${CERT_CN}, DAYS=${CERT_DAYS})..."
openssl req -x509 -nodes -days "${CERT_DAYS}" -newkey rsa:2048 \
  -keyout "${OUT_DIR}/server.key" \
  -out "${OUT_DIR}/server.crt" \
  -subj "/C=${CERT_C}/ST=${CERT_ST}/L=${CERT_L}/O=${CERT_O}/OU=${CERT_OU}/CN=${CERT_CN}" \
  -addext "basicConstraints=critical,CA:false" \
  -addext "keyUsage=critical,digitalSignature,keyEncipherment" \
  -addext "extendedKeyUsage=serverAuth" \
  -addext "subjectAltName=${SAN_LIST}"

chmod 600 "${OUT_DIR}/server.key"
chmod 644 "${OUT_DIR}/server.crt"

echo "[2/2] Nginx 证书生成成功！核心信息如下："
openssl x509 -in "${OUT_DIR}/server.crt" -noout -subject -dates -ext subjectAltName
