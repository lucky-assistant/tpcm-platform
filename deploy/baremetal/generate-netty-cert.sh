#!/usr/bin/env bash
# ============================================================================
# 后端 Netty 终端长连接独立证书生成脚本
# 部署路径：/opt/trusttpcm/scripts/generate-netty-cert.sh
# 重要安全原则：
#   本脚本生成的 CA 与服务端证书专用于后端 Netty (9010) 客户端安全长连接，
#   与前端 Nginx (8891) 单向 HTTPS 证书完全隔离，严禁与 Nginx 共用根证书！
# 用法：
#   ./generate-netty-cert.sh [输出目录] [服务端IP]
# ============================================================================
set -euo pipefail

OUT_DIR="${1:-/opt/trusttpcm/certs/netty}"
SERVER_IP="${2:-127.0.0.1}"
CERT_DAYS="${3:-${CERT_DAYS:-3650}}"

mkdir -p "${OUT_DIR}"
cd "${OUT_DIR}"

echo "[1/3] 生成后端 Netty 独立根 CA 证书 (ca.key / ca.crt)..."
openssl genrsa -out ca.key 2048
openssl req -x509 -new -nodes -key ca.key -sha256 -days "${CERT_DAYS}" \
  -subj "/C=CN/ST=Beijing/L=Beijing/O=ACJS_NETTY_CA/OU=ACJS/CN=TPCM-Netty-Root-CA" \
  -out ca.crt

echo "[2/3] 生成后端 Netty 服务端私钥与 CSR..."
openssl genrsa -out server.key 2048
openssl req -new -key server.key \
  -subj "/C=CN/ST=Beijing/L=Beijing/O=ACJS_NETTY_CA/OU=ACJS/CN=${SERVER_IP}" \
  -out server.csr

cat > server-ext.cnf <<EOF
basicConstraints=critical,CA:false
keyUsage=critical,digitalSignature,keyEncipherment
extendedKeyUsage=serverAuth
subjectAltName=IP:${SERVER_IP},IP:127.0.0.1,DNS:localhost
EOF

echo "[3/3] 使用 Netty 独立根 CA 签发服务端证书 (server.crt)..."
openssl x509 -req -in server.csr -CA ca.crt -CAkey ca.key -CAcreateserial \
  -out server.crt -days "${CERT_DAYS}" -sha256 -extfile server-ext.cnf

rm -f server.csr server-ext.cnf
chmod 600 ca.key server.key
chmod 644 ca.crt server.crt

echo "Netty 独立证书已生成至 ${OUT_DIR}："
ls -la "${OUT_DIR}"
openssl x509 -in server.crt -noout -subject -issuer -dates -ext subjectAltName
