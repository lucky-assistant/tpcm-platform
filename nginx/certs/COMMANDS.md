# 可信管理平台 (TPCM) Nginx 单向 HTTPS 证书生成说明与常用命令

> **信任域说明**：本目录生成的 RSA 证书**专用于前端 Nginx（8891 端口）单向 HTTPS 终结**，与后端 Netty（9010 端口）终端长连接证书（`/opt/trusttpcm/certs/netty/`）完全隔离，互不共用根证书，交付现场可随时替换为客户自有域名或企业 CA 证书。

## 1. 默认证书主题与参数说明

| 参数 / 环境变量 | 默认值 | 说明 |
| :--- | :--- | :--- |
| `CERT_DAYS`（第 2 参数） | `3650`（10 年） | 证书有效期天数；例如 30 年传入 `10950` |
| `CERT_IP`（第 3 参数） | `127.0.0.1` | 证书默认 IP 与 CN（可通过 `CERT_CN` 单独指定域名） |
| `CERT_O` | `ACJS_CA` | 组织名称（Organization） |
| `CERT_OU` | `ACJS` | 部门名称（Organizational Unit） |
| `CERT_C` / `CERT_ST` / `CERT_L` | `CN` / `Beijing` / `Beijing` | 国家 / 省市 / 城市 |
| `SAN` | `IP:127.0.0.1,DNS:localhost,DNS:tpcm.local` | 若传入非 `127.0.0.1` 的 IP，自动追加进 SAN |

## 2. 一键生成证书命令

```bash
# 默认生成 10 年（3650 天）有效期证书
chmod +x generate_cert.sh
./generate_cert.sh /opt/trusttpcm/nginx/conf/certs

# 指定生成 30 年（10950 天）有效期证书（CN=127.0.0.1, O=ACJS_CA, OU=ACJS）
./generate_cert.sh /opt/trusttpcm/nginx/conf/certs 10950 127.0.0.1

# 通过环境变量自定义主题与有效期
CERT_O=ACJS_CA CERT_OU=ACJS CERT_DAYS=10950 ./generate_cert.sh /opt/trusttpcm/nginx/conf/certs
```

## 3. 使用 `openssl-san.cnf` 手工生成
```bash
openssl req -x509 -nodes -days 10950 -newkey rsa:2048 \
  -keyout server.key \
  -out server.crt \
  -config openssl-san.cnf \
  -extensions v3_ca
chmod 600 server.key && chmod 644 server.crt
```

## 4. 核验证书信息与重载 Nginx
```bash
openssl x509 -in /opt/trusttpcm/nginx/conf/certs/server.crt -noout -subject -dates -ext subjectAltName
/opt/trusttpcm/nginx/nginx.sh reload
```
