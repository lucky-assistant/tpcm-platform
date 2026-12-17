# 业务域类型目录（一域一文件）

新增业务模块时，按业务域在此目录独立建文件（与 `src/api/modules/`、`src/views/biz/` 一一镜像对应），严禁把多个业务域的类型堆进单个大文件：

- `src/types/modules/order.ts` ↔ `src/api/modules/order.ts` ↔ `src/views/biz/order/`
- `src/types/modules/device.ts` ↔ `src/api/modules/device.ts` ↔ `src/views/biz/device/`
