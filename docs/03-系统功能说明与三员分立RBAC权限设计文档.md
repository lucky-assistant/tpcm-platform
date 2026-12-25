# 03 - 系统功能说明与三员分立 RBAC 权限设计文档

## 一、三员分立默认架子与权限码驱动 RBAC 体系

可信管理平台（`tpcm-platform`）出厂预置标准**三员分立**角色与账号架子，同时保留内置 `admin` 创世超级管理员作为全站唯一最高权；运行期统一遵循**“Fail-Closed（默认拒绝）+ 权限码驱动 + 行级数据范围约束”**的显式 RBAC 原则，客户既可直接沿用三员架子，也可按组织与部门灵活创建分部授权官与自定义角色。

### 1. 内置账号与默认角色矩阵

| 用户 ID | 登录账号 | 角色 ID | 角色编码 | `builtin_flag` | 出厂 `data_scope` | 出厂默认菜单与按钮权限范围 | 内置不可变保护 |
| :---: | :--- | :---: | :--- | :---: | :---: | :--- | :--- |
| `10001` | `admin` | `20001` | `super_admin` | `1` | `1`（全部） | 全站所有菜单、接口与数据范围（L0 唯一最高权，免配直通） | 账号与角色均不可删除、不可停用、不可改权/改资料、不可重置密码/踢下线；仅 `admin` 自身可在个人中心改资料与密码；全站唯一可对外分配 `super_admin` 角色 |
| `10002` | `sysadmin` | `20002` | `sys_admin` | `1` | `1`（全部） | 组织部门(全)、用户管理(增/改/删/重置密码/解锁/强踢/导出，默认不含 `sys:user:assign-role`)、菜单与权限(查看/编辑展示属性与启停，受控运维禁止新增与删除)、数据字典(全)、定时任务监控(全)、系统升级管理(全)、运行监控总览(全) | 账号不可删除、不可停用、不可剥离 `sys_admin`；内置账号仅超管可维护 |
| `10003` | `secadmin` | `20003` | `sec_admin` | `1` | `1`（全部） | 用户管理(查看/编辑/解锁/强踢 + `sys:user:assign-role`，默认不含增删用户与改密)、角色与权限(全)、安全与系统参数(全)、第三方应用凭证(全) | 账号不可删除、不可停用、不可剥离 `sec_admin`；作为专职安全授权官可在自身 `dataScope` 上限内向自定义角色分配全量启用菜单及分配非超管角色，但不可修改 4 个内置角色、不可触碰任何超管账号与 `super_admin` 角色 |
| `10004` | `audadmin` | `20004` | `aud_admin` | `1` | `1`（全部） | 仅【安全审计中心 → 审计日志查询 / 导出审计日志】 | 账号不可删除、不可停用、不可剥离 `aud_admin` |

> **说明**：全部 4 个预置内置账号初始密码均为 `Trust@14723`，且 `pwd_reset_flag = 1`，首次登录强制改密；4 个内置角色（`builtin_flag = 1`）均不可删除、不可停用、不可修改角色编码。

---

## 二、四层权限分级模型与能力边界矩阵

系统在 `LoginUser` 中显式区分四类权限主体（不再依赖散落字符串判断）：

| 权限层级 | 判定规则（`LoginUser`） | 用户可见与管理范围 | 角色管理与授权树范围 | 菜单管理范围（`sys_menu`） | 不可突破的硬防线 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **L0 创世超管** | `isBuiltinSuperAdmin()`：登录账号为 `admin` **且**持有 `super_admin` 角色 | 可见并管理全部账号（含所有 L1 自定义超管与 L2 普通管理员）；**唯一**可分配 `super_admin` 角色 | 可见全部角色；可维护除 `super_admin` 外的全部内置与自定义角色 | 可查看（含启用/停用/隐藏）并受控编辑全站菜单展示属性与启停（禁止新增/删除或修改技术关键字段与 `license_module`） | `admin` 账号与 `super_admin` 角色（`20001`）受不可变保护，仅个人中心维护自身资料密码 |
| **L1 自定义超管** | `isCustomSuperAdmin()`：持有 `super_admin` 角色但非 `admin` | 可见**自身 + 全部非超管账号**（隐藏 `admin` 与其他 L1）；可编辑自身基础资料，可管理全部普通管理员/用户 | 可见全部角色；可维护除 `super_admin` 外的全部内置与自定义角色；下拉框隐藏 `super_admin` | 可查看（含启用/停用/隐藏）并受控编辑全站菜单展示属性与启停（禁止新增/删除或修改技术关键字段与 `license_module`） | 严禁查看或操作 L0 与其他 L1；严禁修改或分配 `super_admin`；严禁修改自身角色/停用/删号/自重置密码/踢自己 |
| **专职授权官** | `isSecurityGrantAdmin()`：非超管，且持有内置 `sec_admin` 角色**或**完整拥有 6 个角色授权核心权限（`sys:role:view/create/update/delete/grant` + `sys:user:assign-role`） | 隐藏所有超管账号；按自身 `dataScope` 过滤用户；不可维护其他内置账号；可给自身 `dataScope` 内的普通用户分配非超管角色 | 角色授权树**可见全量启用菜单**并可向自定义角色分配全部菜单；角色列表与下拉框按自身 `dataScope` 过滤且隐藏 `super_admin` | 需另具备 `sys:menu:*` 权限码，且仍按自身已拥有菜单子树收敛 | 严禁超出自身 `dataScope`；严禁查看/探测/分配 `super_admin`；严禁修改 4 个内置角色定义；严禁修改自身角色或自重置密码 |
| **其他普通管理员** | `!isSuperAdmin() && !isSecurityGrantAdmin()`（含 `sys_admin`、`aud_admin` 及普通自定义管理员） | 隐藏所有超管账号；按自身 `dataScope` 过滤；无论是否拥有 `sys:user:assign-role`，均**禁止编辑/删号/改密/强踢持有更高权限角色的账号** | 角色授权树仅见自身 `permCodes` 子树；仅可操作/分配**功能权限 ⊆ 自身 `permCodes` 且 `dataScope` ≤ 自身上限**的角色 | 仅可见（含启用/停用）并操作自身及全部子孙节点均归属自己的菜单子树 | 严禁越权创建高于自身权限的角色或账号；严禁修改内置角色、自身角色或自重置密码；严禁修改含他人子权限的共享父目录 |

---

## 三、三大核心权限域的防越权底线与路由约定

### 1. 菜单与权限（`SysMenuService`）
- **路由与接口命名约定（全站统一“前端页面单数 + 后端 REST 复数”）**：
  - 数据库 `sys_menu.route_path`（前端动态路由）：`/system/menu`（同 `/system/dept`、`/system/user`、`/system/role`、`/system/dict`）；
  - 后端 Controller 与前端 `src/api/menu.ts`：`/tpcm/system/menus`（同 `/system/depts`、`/system/users`、`/system/roles`、`/system/dicts`）。
- **受控运维模式（与定时任务监控一致）**：菜单节点由研发通过初始化/升级 SQL 出厂预置，**严禁前端或 HTTP 接口新增、物理删除菜单**（已移除 `POST /system/menus` 与 `DELETE /system/menus/{id}` 及对应 `sys:menu:create`/`sys:menu:delete` 按钮）；编辑接口仅允许修改 `menuName`、`iconName`（仅页面菜单）、`sortOrder`、`statusFlag`（仅页面/按钮）、`remarkText` 等安全展示与启停属性，强制锁定 `parentId`、`menuType`、`permCode`、`routePath`、`componentPath`、`visibleFlag` 与 `licenseModule` 不可篡改。
- **一级目录禁停用与防自锁保护**：一级目录仅作为分组容器不允许停用（其下页面全部停用后侧边栏自动隐藏空目录）；菜单管理自身入口（`sys:menu:view`、`sys:menu:update`）禁止停用，防止管理员误操作自锁。
- **启用/停用菜单权限**：由 `sys:menu:update` 控制；超管可启停全站已授权的非受保护页面/按钮，普通管理员仅可启停自身及所有后代均归属自己的节点；停用节点在侧边栏与角色授权树中立即不可见（并自动剔除父目录已停用的孤儿节点）。
- **安全拦截**：非超管禁止修改或停用包含他人权限的共享父目录，禁止编辑未获授权的空 `permCode` 节点。

### 2. 角色与三级权限树（`SysRolePermService`）
- 角色授权采用 `check-strictly` 三规则联动：勾选子节点自动补全祖先目录，取消父节点自动取消全部后代，勾选页面节点不强行全选写按钮（支持只读授权）。
- `GET /system/roles/{roleId}/perm-ids` 与 `/dept-ids` 同样校验操作者读取权限，阻断非超管通过 ID 探测 `super_admin` 或超范围角色配置（防 IDOR）。
- 角色停用、改编码、改数据范围或改菜单授权后，事务提交后自动踢出该角色下所有在线用户的会话并经 SSE 推送退登提醒。

### 3. 用户管理（`SysUserService`）
- **所属部门（`dept_id`）全局必填**：前后端与数据库均强制非空，新增或调整部门时拦截已停用部门（编辑未改部门兼容历史停用部门）。
- **分配角色由独立权限码 `sys:user:assign-role` 控制**：无该权限时新增必须空角色、编辑不改原角色；编辑当前登录人自身账号时（含 L1 自定义超管与 L2 普通管理员）强制禁用角色修改。
- **用户密码重置**：统一重置为系统参数 `security.password.default_init` 并置 `pwd_reset_flag = 1`；全员禁止在用户管理中重置自身密码或创世 `admin` 密码，必须走个人中心验旧改密。
- **前置校验顺序**：`saveUser` 严格按“参数归一化 → 目标用户权限与保护拦截 → 部门与角色边界校验 → 核心写入 → 事务提交后踢出旧会话”执行，避免在拦截越权前泄漏部门/角色信息。

---

## 四、五级行级数据权限（L2 DataScope）与前后端体验联动

- **五级范围**：`1` 全部数据权限、`2` 自定部门数据权限、`3` 本部门及以下、`4` 仅本部门、`5` 仅本人；多角色取并集，无角色或异常值按 Fail-Closed 降级为仅本人（`5`）。
- **后端强制执行**：通过显式调用 `DataScopeHelper.apply(wrapper, deptIdCol, ownerIdCol)` 拼接类型安全 SQL 条件，兼容 MySQL / PostgreSQL，未登录上下文强制拼 `1 = 0`。
- **前端顺滑联动**：`GET /tpcm/auth/me` 下发当前登录人的 `builtinSuperAdmin`、`securityGrantAdmin`、`dataScopeAll` 与 `dataScopeDeptIds`：
  - 在【角色与权限】新建/编辑角色弹窗中，自动灰置超出操作者上限的数据范围档位与越界部门节点，新建时自动选中合法默认档位；
  - 在【用户管理】新增/编辑用户弹窗中，自动灰置超出操作者数据范围的部门节点，新建时自动预选当前所属部门（若在范围内）；
  - 前端灰置仅优化体验，最终安全裁决始终由后端 Service 层强制执行。

---

## 五、数据字典标签颜色（`tag_style`）契约

- 标签颜色 `tag_style` 归属于**字典数据项表 `sys_dict_item`**（字典类型主表 `sys_dict_type` 无此字段），全站 `DictTag` 组件依赖该字段渲染语义状态标签，**管理页弹窗必须保留该选择项**。
- 后端 `SysDictService` 对 `tag_style` 执行白名单归一化校验，仅允许 `primary` / `success` / `warning` / `danger` / `info`，空值默认回落为 `primary`，非法值直接拒绝落库；内置核心字典（`sys_common_status`、`sys_exec_result`、`sys_audit_action`、`sys_login_event`）禁止删除或修改编码。

---

## 六、口令安全与 SM3 摘要单 Token 会话机制

1. **国密口令传输与存库**：前端采用服务端 SM2 公钥（C1C3C2）+ 毫秒时间戳防重放加密口令，后端采用独立随机盐 + `PBKDF2-HMAC-SM3`（200,000 轮）存库。
2. **SM3 摘要单 Token（无 Cookie）**：
   - 前端持有 64 字符 `HMAC-SM3` 访问令牌，通过 `Authorization: Bearer <token>` 传递；
   - 服务端仅以 `SM3(token)` 摘要作为索引，Redis 会话键 `tpcm:auth:token:<64位hex>` 长度仅 **80 字节**，单条会话 Value（`LoginUser` JSON）约 **0.5 ~ 2 KB**，属于轻量小 Key；
   - 支持**空闲超时（60 秒节流滑动续期）+ 绝对最大在线时长**双上限控制，到期经本地单调时钟巡检 + 集群原子去重后通过 SSE 推送退登并异步记入登录安全审计日志。
3. **强制改密受限态**：当 `passwordChangeRequired == true` 时，`TokenAuthenticationFilter` 仅放行 `/auth/change-password`、`/auth/me`、`/auth/logout`、`/auth/public-key`、`/sse/connect`，拦截其余所有业务接口并返回业务码 `4011`。

---

## 七、安全回归与四场景自动化验收

权限闭环已通过以下后端自动化测试集持续回归校验（执行 `mvn test` 全量运行）：
- `PermissionAndDataScopeTest`：Fail-Closed 鉴权、DataScope 兜底、L0/L1/专职授权官身份判定；
- `SysMenuAndRoleSecurityTest`：菜单防越权（`*:*:*`、父目录归属、共享目录保护、空 `permCode` 保护）、角色防越权与 `super_admin` 不可变保护；
- `SysUserServiceSecurityTest`：L0/L1/L2 用户隔离、内置账号防删停、无 `sys:user:assign-role` 防高权改密接管；
- `RbacFourScenarioAcceptanceTest`：串联全部真实服务的四大端到端场景联动验收（L0 创世超管 → L1 自定义超管 → 专职授权官/分部授权官 → 普通自定义管理员）。

---

## 八、平台级软件授权（License）扩展接缝设计

当前平台已预留轻量化、默认全放行的授权扩展接缝（未注册实现 Bean 时对现有开发、测试与运行零影响），后续授权方案定型后只需实现对应 SPI 即可生效：

1. **菜单授权模块列（`sys_menu.license_module`）**：
   - 新增可空列 `license_module VARCHAR(64) DEFAULT NULL`，存量预置菜单默认均为 `NULL`；
   - **统一规则（整组控 / 单菜单控）**：`NULL` 表示基础必选或自动继承上级目录/菜单的授权模块编码；打在一级目录上即整组管控其下全部页面与按钮，打在单个二级菜单上即单菜单管控；若某目录下全部子菜单均未获授权，空目录将在侧边栏导航树与角色权限树中自动裁剪；
   - **出厂只读元数据**：`license_module` 属于厂商商业边界，前端【菜单与权限管理】不展示该列也不提供录入/修改入口，后端 `MenuSaveDTO` / `MenuTreeVO` 均不透出该字段，编辑已有菜单时强制保留库中原值，统一由初始化或升级 SQL 维护。
2. **框架层 SPI 接缝与状态码（`tpcm-framework`）**：
   - `PlatformLicenseGuard`：定义运行态 `LicenseState`（`VALID` / `READ_ONLY` / `INVALID`）、模块校验 `isModuleAllowed(String moduleCode)` 与受限态白名单 `isPathAllowedWhenRestricted(String servletPath, String httpMethod)`；
   - `PermLicenseChecker`：桥接框架层与 `tpcm-system`（由 `SysMenuLicenseSupport` 实现），避免模块反向依赖；
   - 标准业务状态码：`LICENSE_INVALID(4013)`（无效/过期，仅放行 `/auth/me`、`/auth/logout`、`/auth/public-key`、`/sse/connect`、匿名路径与授权导入白名单）、`LICENSE_READ_ONLY(4014)`（宽限只读期，额外放行 `GET`/`HEAD`/`OPTIONS`）。
3. **4 处运行期生效挂载点**：
   - `TokenAuthenticationFilter`：前置拦截授权受限态（先于强制改密 `passwordChangeRequired` 校验）；
   - `PermissionChecker`：在 `isSuperAdmin()` 放行之前先校验目标权限所属模块是否已获授权（`hasAny` 自动继承），确保超级管理员也无法越过授权边界；
   - `SysMenuService`：导航树（`buildUserNavMenuTree`）与管理树（`listManageMenuTree`）按 `license_module`（含祖先继承）裁剪，支持关键字搜索；增删改提交后清理授权映射缓存；
   - `SysRolePermService`：角色授权树（`listFullPermTree`，含空目录裁剪）、超管默认权限列表（`listPermIdsByRoleId`）及登录权限码聚合（`aggregateMenuPermCodes`）同步过滤，并拒绝向角色授予未授权模块菜单。
4. **后续接入方式**：
   - 在业务或安全模块注册一个实现 `PlatformLicenseGuard` 的 Spring Bean（及按需实现终端数校验 `TerminalLicenseChecker`），并给 `sys_menu` 中需控售的目录或菜单写入 `license_module` 编码；
   - 存量数据库平滑升级 SQL：`ALTER TABLE sys_menu ADD COLUMN IF NOT EXISTS license_module VARCHAR(64) DEFAULT NULL;`（MySQL 去除 `IF NOT EXISTS`）。
