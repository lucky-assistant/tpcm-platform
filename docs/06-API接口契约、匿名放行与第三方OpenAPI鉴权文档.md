# 06 - API 接口契约、匿名放行与第三方 OpenAPI 鉴权文档

本文档规定 `tpcm-platform` 前后端及跨系统交互的**统一接口契约**、**标准错误码字典**、**三层防重与幂等防线**、**三级接口访问控制体系**，并完整给出**第三方系统对接（OpenAPI）五步验签协议与 7 大实战场景代码示例**。

---

## 一、全局接口契约与标准错误码字典

### 1.1 基础通信约定
- **全局路径前缀**：`server.servlet.context-path = /tpcm`（所有业务接口、SSE 连接及第三方开放接口均以 `/tpcm` 开头）；
- **字符集与时间格式**：统一采用 `UTF-8`；日期时间字符串默认格式 `yyyy-MM-dd HH:mm:ss`（东八区 `GMT+8`）；
- **长整型防精度丢失**：所有 `Long` / `BigInteger` 字段（含 19 位雪花主键 `id`）在响应 JSON 中自动序列化为 `String` 字符串。

### 1.2 统一响应体 `ApiResult<T>` 与分页结构 `PageResult<T>`

```json
{
  "code": 200,
  "message": "操作成功",
  "data": {
    "records": [
      {
        "id": "10001",
        "userAccount": "admin",
        "userName": "超级管理员"
      }
    ],
    "total": 42,
    "pageNum": 1,
    "pageSize": 10,
    "pages": 5,
    "hasPrevious": false,
    "hasNext": true
  },
  "traceId": "9f82c1d4a7e04b12",
  "timestamp": 1764419400125
}
```

> **分页保护红线**：请求继承 `PageQuery`（默认 `pageNum = 1, pageSize = 10`），后端 `MybatisPlusConfig` 硬性锁定单页上限 **`maxLimit = 500`**，防止恶意传入超大 `pageSize` 拉垮数据库内存。

### 1.3 标准错误码字典（`ResultCode`）

| 业务状态码 (`code`) | 枚举常量名 | 默认中文提示 | 前端 / 调用方标准处理动作 |
| :---: | :--- | :--- | :--- |
| **`200`** | `SUCCESS` | 操作成功 | 正常解包读取 `data` |
| **`400`** | `BAD_REQUEST` | 请求参数校验不通过 | 提示具体字段校验失败原因 |
| **`4002`** | `CRYPTO_VERIFY_FAILED` | 安全加密报文解密或签名校验失败 | 核查 SM2 公钥或数字信封签名摘要 |
| **`401`** | `UNAUTHORIZED` | 登录状态已失效或尚未登录，请重新登录 | 防抖弹出会话失效提示并引导回 `/login` |
| **`4011`** | `PASSWORD_EXPIRED` | 密码已超出有效周期或需首次强制修改 | 拦截业务操作，强制跳转至改密面板完成改密 |
| **`4012`** | `OPENAPI_AUTH_FAILED` | 第三方应用凭证无效或签名校验失败 | 检查 `AppKey`、时间戳偏差、Nonce 重放或 `HMAC-SM3` 签名 |
| **`403`** | `FORBIDDEN` | 抱歉，您没有执行该操作的权限 | 提示无权限（含 RBAC 权限不足或 IP/Scope 不在白名单） |
| **`404`** | `NOT_FOUND` | 请求的资源或接口不存在 | 检查请求 URI 路径 |
| **`405`** | `METHOD_NOT_ALLOWED` | 不支持当前 HTTP 请求方法 | 检查 GET/POST/PUT/DELETE 方法 |
| **`409`** | `CONFLICT_DUPLICATE` | 数据已存在，请勿重复添加 | 触发数据库唯一约束冲突，提示修改重复编码 |
| **`429`** | `TOO_MANY_REQUESTS` | 访问过于频繁，请稍后再试 | 触发 `@RateLimit` 或第三方专属 QPS 限流，退避重试 |
| **`4291`** | `REPEAT_SUBMIT` | 请求正在处理中，请勿重复提交 | 触发 `@RepeatSubmit` 3 秒短窗防手抖拦截 |
| **`4292`** | `IDEMPOTENT_REJECT` | 幂等凭证无效或请求已被处理 | 触发 `@Idempotent` 一次性令牌核销或外部业务单号幂等拦截 |
| **`500`** | `INTERNAL_ERROR` | 系统内部繁忙，请稍后重试 | 携带返回报文中的 `traceId` 在日志中精准定位堆栈 |

---

## 二、三层防重与幂等防线

### 2.1 纵深三层防重与幂等体系

| 防线层级 | 核心组件 / 注解 | 原理与适用场景 | 使用方式 |
| :--- | :--- | :--- | :--- |
| **第一层：防手抖连点** | `@RepeatSubmit` (`RepeatSubmitAspect`) | 基于 `调用者身份 + URI + 入参SM3摘要` 在短窗口（默认 `3000ms`）原子加锁，拦截前端按钮连点与网络抖动重发；业务异常时自动释放锁允许重试 | 贴在常规新增/修改接口：`@RepeatSubmit(intervalMs = 3000)` |
| **第二层：跨时间窗严格幂等** | `@Idempotent` (`IdempotentAspect`) | ① **`TOKEN` 模式**：前端预取一次性 `X-Idempotent-Token`，进入接口瞬间 `getAndDelete` 消费即焚；<br/>② **`BIZ_KEY` 模式**：按请求头 `X-Idempotent-Key` 锁住外部单号（默认 24 小时，业务异常自动释放便于重试） | 核心资金/审批表单贴 `@Idempotent(mode = Mode.TOKEN)`；第三方推送贴 `@Idempotent(mode = Mode.BIZ_KEY)` |
| **第三层：数据库物理兜底** | `(唯一列, deleted_id)` 联合唯一索引 + `GlobalExceptionHandler` | 极端并发穿透前两层时，由数据库唯一索引物理拦截撞车，全局异常处理器自动捕获 `DuplicateKeyException` 转化为 `409` 友好提示 | 遵循《02-数据库设计规范与14张核心表字典文档》建表即可自动生效 |

---

## 三、三级接口访问控制详解

```mermaid
flowchart TD
    Req["HTTP 请求进入 (/tpcm/**)"] --> CheckOpen{"方法/类标注了<br/>@OpenApiAuth ?"}
    CheckOpen -- "是 (通道三：第三方系统接入)" --> OpenFilter["OpenApiAuthFilter 五步验签<br/>AppKey状态 -> 选填IP白名单 -> ±5min时间戳&Nonce<br/>-> HMAC-SM3验签 -> 选填Scope&QPS限流"]
    OpenFilter --> InjectOpen["注入 OpenApiContextHolder<br/>放行进入开放接口"]

    CheckOpen -- "否" --> CheckAnon{"标注了 @AnonymousAccess<br/>或在 ignore-urls 白名单?"}
    CheckAnon -- "是 (通道二：公开免登录放行)" --> AnonPass["AnonymousUrlRegistry 自动 permitAll<br/>(仍受 XSS 清洗与 @RateLimit IP 限流保护)"]

    CheckAnon -- "否 (通道一：默认前端登录态访问)" --> TokenFilter["TokenAuthenticationFilter<br/>校验 Bearer 单Token + 60s节流滑动续期<br/>+ 强制改密受限态拦截(4011)"]
    TokenFilter --> PermCheck["@PreAuthorize('@perm.has(...)')<br/>RBAC 细粒度权限码核验"]
```

### 通道二：公开免登录接口声明方式（`@AnonymousAccess`）
无需再去 `SecurityConfig` 中硬编码维护长串易错的 URL 字符串！只需在需要免登录访问的 Controller 方法或类上贴上 `@AnonymousAccess`（启动时由 `AnonymousUrlRegistry` 自动扫描注册进 `permitAll`），强烈建议配合 `@RateLimit` 防止恶意刷接口：

```java
@AnonymousAccess
@RateLimit(windowSeconds = 60, maxRequests = 30)
@GetMapping("/public/announcement")
public ApiResult<List<NoticeVO>> publicNotices() {
    return ApiResult.ok(noticeService.listLatest());
}
```

---

## 四、通道三：第三方系统 OpenAPI 鉴权协议与极简发证策略

### 4.1 “1 项必填 + 4 项按需选填”极简灵活凭证模型（`sys_open_app`）

在管理后台【第三方应用凭证】页面创建对接凭证时，彻底告别繁琐配置：
- **唯一必填项**：**应用名称 `appName`**（如“集团财务系统”），点击保存即自动生成公开 `AppKey` 并**一次性弹窗展示明文 `AppSecret`**（服务端经国密 SM4 主密钥加密存入 `app_secret_cipher`，支持随时一键轮换密钥 `rotate-secret` 或停用熔断）。
- **4 项高级安全策略全部为可空选填**（不填默认不限制，大型政企严管场景按需填写）：
  1. `ip_whitelist`（选填）：允许调用的单 IP 或 CIDR 子网（如 `10.20.0.0/16, 192.168.1.50`）；
  2. `perm_codes`（选填）：允许访问的 `@OpenApiAuth("scope")` 权限码（逗号分隔，空或 `*` 代表开放全部开放接口）；
  3. `rate_limit_qps`（选填）：该应用独立每秒请求上限（如 `50` QPS）；
  4. `expire_time`（选填）：合作到期截止时间（空代表长期有效）。

### 4.2 标准国密 `HMAC-SM3` 五步签名协议规范

第三方调用 `/tpcm/open/**` 接口时，必须在 HTTP Header 中携带以下 4 个标准鉴权头：

| HTTP 请求头名称 | 示例值 | 说明 |
| :--- | :--- | :--- |
| **`X-App-Key`** | `ak_8f92a1b3c4d5e6f7` | 系统分配的公开应用标识 |
| **`X-Timestamp`** | `1764419400125` | 当前 UTC 毫秒时间戳（服务端校验与本机误差不超过 **±5 分钟**） |
| **`X-Nonce`** | `a1b2c3d4e5f6478990123456789abcde` | 每次请求唯一随机串（服务端在 `RedisUtils` 锁存 6 分钟，**100% 阻断抓包重放**） |
| **`X-Signature`** | `64位小写十六进制串` | 使用 `AppSecret` 对规范化待签串计算的 **国密 `HMAC-SM3`** 签名值 |

#### 规范化待签名原文（Canonical String）拼接公式：
按固定 6 行使用换行符 `\n` 连接（注意：`REQUEST_TARGET` 包含 `/tpcm` 上下文前缀，若存在非空查询参数则拼接为 `requestUri + "?" + queryString` 防参数篡改；无请求体时 `rawBody` 取空串 `""`；`multipart/form-data` 文件上传场景直接在第 6 行填入请求头 `X-File-Sm3` 预计算摘要，不再二次哈希）：

```text
CanonicalString =
    X-App-Key + "\n" +
    X-Timestamp + "\n" +
    X-Nonce + "\n" +
    HTTP_METHOD_UPPERCASE + "\n" +
    REQUEST_TARGET + "\n" +
    BODY_SM3_HEX   # 普通请求为 SM3_HEX(rawBody)；multipart 上传直接取 X-File-Sm3 原值

X-Signature = HMAC_SM3_HEX(AppSecret, CanonicalString)
```

> **零成本对接福利**：可直接将 `tpcm-common` 中的单文件 `OpenApiSignUtils.java`（含完整可运行 `main` 示例）发给合作方 Java 研发团队，普通接口调用 `OpenApiSignUtils.buildSignedHeaders(...)`，大文件流上传调用 `OpenApiSignUtils.signWithDigest(...)` 一行代码即可生成全套合规请求头！

---

## 五、第三方系统对接 7 大实战场景完整指南

### 场景 1：查询公共基础数据（GET 无请求体）
- **适用需求**：外部系统拉取标准数据字典、公共行政区划或商品分类。
- **后端写法**：
  ```java
  @RestController
  @RequestMapping("/open/basic")
  public class OpenBasicController {

      @OpenApiAuth("open:dict:read")
      @GetMapping("/dicts/{dictCode}")
      public ApiResult<List<DictItemVO>> queryDict(@PathVariable String dictCode) {
          return ApiResult.ok(dictService.listEnabledByCode(dictCode));
      }
  }
  ```
- **签名要点**：`httpMethod = "GET"`，`requestUri = "/tpcm/open/basic/dicts/sys_common_status"`，`rawBody = ""`。

---

### 场景 2：查询按调用方归属隔离的私有业务数据（`OpenApiContextHolder`）
- **适用需求**：多个外部合作商/子系统调用同一个订单查询接口，**严禁 A 系统越权查看到 B 系统的数据**！
- **后端写法**：`OpenApiAuthFilter` 验签通过后已自动将当前凭证身份绑定至线程上下文 `OpenApiContextHolder`，业务层直接读取 `appKey` 或 `appId` 作为强制过滤条件（严禁相信入参传来的 `appKey`）：
  ```java
  @OpenApiAuth("open:order:read")
  @GetMapping("/orders/{orderNo}")
  public ApiResult<OrderDetailVO> getMyAppOrder(@PathVariable String orderNo) {
      // 从安全上下文获取真实经过验签的调用方 AppKey，物理隔离跨租户/跨应用数据！
      String callerAppKey = OpenApiContextHolder.getAppKey();
      return ApiResult.ok(orderService.getByOrderNoAndOwnerApp(orderNo, callerAppKey));
  }
  ```

---

### 场景 3：调用写入/下发指令接口（携带外部流水号严格幂等防重）
- **适用需求**：HR 系统推送新员工入职、ERP 推送出库指令。当网络超时触发对方重推时，需确保即使更换了新的 `X-Nonce` 通过了验签，同一笔业务单号也绝不重复生成两条单据。
- **后端写法**：叠加 `@OpenApiAuth` + `@Idempotent(mode = Idempotent.Mode.BIZ_KEY)`：
  ```java
  @OpenApiAuth("open:order:create")
  @Idempotent(mode = Idempotent.Mode.BIZ_KEY, ttlMinutes = 1440)
  @PostMapping("/orders/push")
  public ApiResult<String> pushOrder(@Valid @RequestBody OpenOrderPushDTO dto) {
      String callerAppKey = OpenApiContextHolder.getAppKey();
      return ApiResult.ok(orderService.acceptExternalOrder(callerAppKey, dto));
  }
  ```
- **调用方约定**：请求头额外携带外部唯一业务流水号 `X-Idempotent-Key: ERP_OUT_20261130_00089`。

---

### 场景 4：大批量数据按游标（Cursor）高性能增量拉取
- **适用需求**：数据中台或 BI 每 5 分钟增量同步数万条变更单据（严禁使用深分页 `pageNum=5000` 导致全表扫描慢 SQL）。
- **契约与后端写法**：采用 `(updateTime, lastId)` 游标推进，每次拉取最多 `500` 条，直至返回列表为空：
  ```java
  @OpenApiAuth("open:sync:pull")
  @GetMapping("/orders/incremental")
  public ApiResult<List<OrderSyncVO>> pullIncremental(
          @RequestParam(defaultValue = "0") Long afterId,
          @RequestParam(defaultValue = "200") int limit) {
      int safeLimit = Math.min(Math.max(1, limit), 500);
      return ApiResult.ok(orderService.listAfterId(OpenApiContextHolder.getAppKey(), afterId, safeLimit));
  }
  ```

---

### 场景 5：跨系统大文件流上传与下载完整性验签（`X-File-Sm3`）
- **痛点解析**：上传几十 MB 的 PDF/ZIP `multipart/form-data` 时，不能把整个二进制流加载进内存拼字符串算签名。
- **标准协议**：
  1. **第三方上传文件**：客户端先用 `DigestUtils.sm3StreamHex(fileInputStream)` 流式算出文件 `SM3` 值放入请求头 **`X-File-Sm3`**，并调用 `OpenApiSignUtils.signWithDigest(...)` 将该摘要直接作为待签串第 6 行（不做二次 SM3 哈希）计算 `X-Signature`；`OpenApiAuthFilter` 使用 `verifyWithDigest` 核验签名，Controller 落盘后再比对 `StoredFileMeta.sm3Digest()`，实现零内存堆积端到端防篡改：
     ```java
     @OpenApiAuth("open:file:upload")
     @PostMapping("/files/upload")
     public ApiResult<FileStorageService.StoredFileMeta> openUpload(
             @RequestHeader("X-File-Sm3") String expectedSm3,
             @RequestParam("file") MultipartFile file) {
         var meta = fileStorageService.store(file, null);
         if (!expectedSm3.equalsIgnoreCase(meta.sm3Digest())) {
             fileStorageService.delete(meta.relativePath());
             throw new BizException("上传文件流 SM3 摘要与声明不一致，传输已损坏");
         }
         return ApiResult.ok(meta);
     }
     ```
  2. **第三方下载文件**：按无请求体 GET 请求生成 `HMAC-SM3` 签名头，服务端通过 `WebFileDownloadUtils.writeStream` 16KB 缓冲流式输出，并在响应头附带 `X-File-Sm3` 供调用方落地核验。

---

### 场景 6：异步长耗时任务完成后反向 Webhook 签名回调通知
- **适用需求**：第三方提交大批量报表生成或异步审批任务，我方后台处理完毕后主动回调对方提供的 `callbackUrl`。
- **服务端回调标准写法**：复用同一套 `OpenApiSignUtils.buildSignedHeaders` 用该应用的 `AppSecret` 为回调报文签名，方便合作方用完全相同的验签逻辑验证通知真伪，并在失败时指数退避重试：
  ```java
  public void sendSignedWebhook(String appKey, String plainAppSecret, String callbackUrl, Object payload) {
      String jsonBody = JsonUtils.toWebSafeJson(payload);
      URI uri = URI.create(callbackUrl);
      Map<String, String> headers = OpenApiSignUtils.buildSignedHeaders(
              appKey, plainAppSecret, "POST", uri.getPath(), jsonBody);
      // 使用 RestClient / HttpClient 携带 headers 发送 POST callbackUrl (超时建议设 5s，失败重试 3 次)
  }
  ```

---

### 场景 7：高敏数据跨公网整包国密 `SM4` 加密交互
- **适用需求**：跨公网传输个人敏感隐私信息，要求除 `HMAC-SM3` 验签外，请求与响应报文体本身也完全不可见。
- **标准协议**：双方无需额外交接新密钥，直接截取 32 位 `AppSecret` 前 32 个十六进制字符（或 `DigestUtils.sm3Hex(appSecret).substring(0, 32)`）派生为 128 位 `SM4` 会话密钥，调用 `Sm4Utils.encryptCbcAutoIv(derivedSm4Key, plainJson)` 将报文加密为 `{"cipherPayload": "ivHex:cipherHex"}` 后再执行外层 `OpenApiSignUtils.sign` 签名发送。

---

## 六、内置核心系统 REST API 清单速查

| 所属模块 | HTTP 方法与完整路径 | 访问级别 / 权限码 | 功能说明 |
| :--- | :--- | :--- | :--- |
| **认证与个人中心** | `GET /tpcm/auth/captcha` | `@AnonymousAccess` | 获取算术图形验证码与服务端国密 SM2 公钥 |
| | `GET /tpcm/auth/public-key` | `@AnonymousAccess` | 单独获取服务端国密 SM2 公钥 |
| | `POST /tpcm/auth/login` | `@AnonymousAccess` | 账号密码 SM2 密文登录并签发单 Token |
| | `GET /tpcm/auth/me` | 登录态 | 获取当前登录人资料、分层身份标识、数据权限范围、角色/权限码与动态菜单树 |
| | `POST /tpcm/auth/change-password` | 登录态（含 `4011` 受限态） | 个人修改密码（同步解除强制改密锁定） |
| | `PUT /tpcm/auth/profile` | 登录态 | 修改个人姓名、手机、邮箱、头像 |
| | `POST /tpcm/auth/logout` | 登录态 | 主动注销销毁单 Token 并关闭 SSE |
| **SSE 实时通道** | `GET /tpcm/sse/connect` | 登录态（Header 鉴权） | 建立 SSE 实时通知与超时主动退登通道 |
| **组织部门** | `GET /tpcm/system/depts/tree` | `sys:dept/user/role:view` | 查询组织部门树（支持按关键字与启用态过滤） |
| | `POST / PUT / DELETE /tpcm/system/depts` | `sys:dept:create/update/delete` | 新增、编辑、逻辑删除部门（受操作者数据范围约束） |
| **用户管理** | `GET /tpcm/system/users/page` | `sys:user:view` | 分页查询用户（自动应用 L0/L1/L2 隔离与行级 DataScope） |
| | `POST / PUT / DELETE /tpcm/system/users` | `sys:user:create/update/delete` | 新增、编辑、逻辑删除用户（分配角色另需 `sys:user:assign-role`） |
| | `POST /tpcm/system/users/reset-password` | `sys:user:reset-pwd` | 管理员重置他人密码为系统默认初始密码（置 `pwd_reset_flag=1`，禁重置自身或 `admin`） |
| | `POST /tpcm/system/users/{id}/unlock` | `sys:user:unlock` | 一键解除密码连续错误锁定 |
| | `POST /tpcm/system/users/{id}/kick` | `sys:user:kick` | 强制踢出在线会话并推送 SSE 下线弹窗 |
| | `GET /tpcm/system/users/export` | `sys:user:export` | FastExcel 流式导出用户列表 |
| **角色管理** | `GET /tpcm/system/roles/list` & `/enabled` | `sys:role:view` / `sys:user:*` | 查询当前操作者可见角色列表（`/list` 支持 `keyword` / `statusFlag` 筛选）及可分配启用角色下拉项 |
| | `POST / PUT / DELETE /tpcm/system/roles` | `sys:role:create/update/delete` | 新增、编辑、删除角色（`super_admin` 不可改，内置角色仅超管可维护属性） |
| | `GET /tpcm/system/roles/perm-tree` | `sys:role:view` | 获取当前操作者可见的三级标准权限资源树 |
| | `GET /tpcm/system/roles/{roleId}/perm-ids` & `/dept-ids` | `sys:role:view` | 查询指定角色已勾选权限 ID 与自定义部门 ID（防越权探测） |
| | `PUT / POST /tpcm/system/roles/grant-perms` | `sys:role:grant` | 保存角色三级权限树授权并在提交后踢出受影响在线会话 |
| **菜单管理** | `GET /tpcm/system/menus/tree` | `sys:menu:view` | 查询管理端菜单与按钮权限树（前端页面路由 `/system/menu`，非超管收敛至自身子树） |
| | `PUT /tpcm/system/menus` | `sys:menu:update` | 受控运维：仅编辑已有菜单名称、图标（页面）、排序、备注与启停状态（一级目录与菜单管理入口禁停用；锁定 `visibleFlag`、技术关键字段与授权模块） |
| **数据字典** | `GET / POST / PUT / DELETE /tpcm/system/dicts/types` | `sys:dict:*` | 字典类型增删改查 |
| | `GET / POST / PUT / DELETE /tpcm/system/dicts/items` | `sys:dict:*` | 字典数据项增删改查（含 `tagStyle` 标签颜色白名单校验） |
| | `GET /tpcm/system/dicts/data/{dictCode}` | 登录态 | 业务页面按字典编码读取缓存启用字典项 |
| | `GET /tpcm/system/dicts/runtime/{dictCode}` | 登录态 | 读取运行时字典快照（含父类型启停状态与全量字典项，支撑选值与历史回显分离） |
| **安全配置** | `GET / PUT /tpcm/system/configs/security-policy` | `sys:config:view` / `update` | 语义化读取与保存口令/锁定/Token 安全策略 |
| | `GET / POST / DELETE /tpcm/system/configs` | `sys:config:view` / `update` | 通用键值参数列表与自定义参数维护 |
| **应用凭证** | `GET / POST / PUT / DELETE /tpcm/system/open-apps` | `sys:openapp:*` | 第三方应用凭证管理（`/list` 支持 `keyword` / `statusFlag` 筛选；创建仅 `appName` 必填） |
| | `POST /tpcm/system/open-apps/{id}/rotate-secret` | `sys:openapp:update` | 一键轮换重置第三方 `AppSecret` |
| **系统升级** | `GET /tpcm/system/upgrades/overview` | `sys:upgrade:view` | 升级概览与记录列表（支持 `versionNo` / `upgradeStatus` 筛选） |
| | `POST /tpcm/system/upgrades/upload` | `sys:upgrade:upload` | 上传 `.tar.gz`/`.zip` 升级包（自动按 `manifest.json` 逐文件校验 SHA-256） |
| | `POST /tpcm/system/upgrades/{id}/execute` & `/rollback` | `sys:upgrade:exec` / `rollback` | 触发受控升级或单次回退上一版（回退失败进入 `ROLLBACK_FAILED` 支持重试） |
| | `GET /tpcm/system/upgrades/{id}/log` | `sys:upgrade:view` | 查看升级/回退执行日志 |
| | `DELETE /tpcm/system/upgrades/{id}` | `sys:upgrade:upload` | 物理删除 `READY`/`FAILED` 升级记录并清理包文件 |
| **审计与监控** | `GET /tpcm/audit/oper/export/check` | `sys:audit:export` | 操作审计导出条数预检（上限 20,000 条） |
| | `GET /tpcm/audit/oper/page` & `/export` | `sys:audit:view` / `export` | 操作审计日志分页检索与主键游标分批 Excel 流式导出 |
| | `GET /tpcm/audit/login/page` | `sys:audit:view` | 登录与会话安全审计日志分页检索 |
| | `GET /tpcm/monitor/db-pool` & `/server` | `sys:monitor:view` | 采集 HikariCP 连接池、慢 SQL 与服务器运行监控指标 |


---

## 七、操作审计入参快照与文件流接口开发规范（补充约定）

为保证操作审计 `request_param` 可回溯、低风险、不误记二进制流，所有新增与改造接口须遵守以下规范：

1. **文件上传接口**：必须使用 Spring MVC 标准 `MultipartFile` / `MultipartFile[]` 接收，**严禁**在 JSON `@RequestBody` 中传递大段 Base64 或 `byte[]`；`AuditLogAspect` 会自动仅记录 `[UploadFile:文件名, size=字节数]` 占位信息。
2. **文件下载/导出接口**：必须直接写入 `HttpServletResponse` 输出流（或使用 `ExcelUtils.exportByBatch` 流式写出），**严禁**返回文件内容大对象。
3. **审计切面兜底**：除跳过 `HttpServletRequest / HttpServletResponse / InputStream / OutputStream / Reader / Writer` 外，对偶发出现的 `byte[]` 与 Spring `Resource` 也仅记大小/文件名占位；脱敏正则覆盖 `password / pwd / secret / token / salt / cipher / privateKey / cert / license / appSecret`。
4. **删除与关键变更语义摘要**：在物理/逻辑删除及密钥轮换等只传 `id` 的接口中，Service 层应在删除前调用 `AuditContext.setSummary("...")` 写入人类可读对象信息（如用户名/账号、角色名/编码、部门名、字典名/编码）；切面在 `finally` 中读取后强制 `AuditContext.clear()`。
5. **审计导出统一标准**：操作审计（`/audit/oper/export`）配套 `/export/check` 预检接口，单次 Excel 导出硬上限 **20,000 条**，超限直接拦截并提示缩小筛选范围；底层采用主键游标分批流式写入。
