-- ============================================================================
-- MySQL 8.0+ / MariaDB 10.6+ 数据库一体化初始化脚本（DDL + 基础数据）
-- 说明：
--   1. 无数据库内置函数（应用层 Java 统一填充审计时间与雪花 ID）；
--   2. 逻辑删除统一采用单列 deleted_id（0-未删除，删除时回填自身主键 id），避免唯一索引冲突；
--   3. 默认内置账号（初始密码均为 Trust@14723，PBKDF2-HMAC-SM3 200,000 轮，首次登录强制改密）：
--      - admin    ：超级管理员（全站所有菜单/接口/数据权限，应急兜底）
--      - sysadmin ：系统管理员（三员分立：组织/用户基础维护/菜单/字典/任务/升级/监控）
--      - secadmin ：安全保密管理员（三员分立：角色权限/用户赋权/安全策略/OpenAPI凭证）
--      - audadmin ：安全审计员（三员分立：仅安全审计日志查看与导出）
-- ============================================================================

-- ============================================================================
-- 第一部分：表结构定义（DDL）
-- ============================================================================

DROP TABLE IF EXISTS sys_dept;
CREATE TABLE sys_dept (
    id              BIGINT        NOT NULL COMMENT '部门主键ID',
    parent_id       BIGINT        NOT NULL DEFAULT 0 COMMENT '父部门ID（0为顶级部门）',
    ancestors       VARCHAR(500)  NOT NULL DEFAULT '0' COMMENT '祖籍路径列表（如 0,100,101）',
    dept_name       VARCHAR(64)   NOT NULL COMMENT '部门名称',
    leader_user_id  BIGINT        DEFAULT NULL COMMENT '部门负责人用户ID',
    phone_number    VARCHAR(32)   DEFAULT NULL COMMENT '部门联系电话',
    sort_order      INT           NOT NULL DEFAULT 0 COMMENT '显示排序号',
    status_flag     SMALLINT      NOT NULL DEFAULT 1 COMMENT '部门状态（1-启用，0-停用）',
    remark_text     VARCHAR(500)  DEFAULT NULL COMMENT '备注说明',
    deleted_id      BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0-未删除，删除时写入自身id）',
    create_by       BIGINT        DEFAULT NULL COMMENT '创建人用户ID',
    create_time     DATETIME      NOT NULL COMMENT '创建时间',
    update_by       BIGINT        DEFAULT NULL COMMENT '最后更新人用户ID',
    update_time     DATETIME      NOT NULL COMMENT '最后更新时间',
    CONSTRAINT pk_sys_dept PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='组织部门树表';

CREATE INDEX idx_sys_dept_parent ON sys_dept (parent_id);

DROP TABLE IF EXISTS sys_user;
CREATE TABLE sys_user (
    id                BIGINT        NOT NULL COMMENT '用户主键ID（雪花算法生成）',
    dept_id           BIGINT        NOT NULL COMMENT '所属部门ID（全局必填，避免数据权限与部门树漏查）',
    user_account      VARCHAR(64)   NOT NULL COMMENT '唯一登录账号',
    user_name         VARCHAR(64)   NOT NULL COMMENT '用户真实姓名或显示名称',
    password_hash     VARCHAR(255)  NOT NULL COMMENT '口令派生哈希值（自描述格式，如 $pbkdf2-sm3$200000$<hex>）',
    password_salt     VARCHAR(64)   NOT NULL COMMENT '每用户独立安全随机盐值',
    phone_number      VARCHAR(32)   DEFAULT NULL COMMENT '联系电话号码',
    email_address     VARCHAR(128)  DEFAULT NULL COMMENT '电子邮箱地址',
    avatar_url        VARCHAR(255)  DEFAULT NULL COMMENT '用户头像访问路径',
    status_flag       SMALLINT      NOT NULL DEFAULT 1 COMMENT '账号状态（1-正常启用，0-停用封禁）',
    pwd_error_count   INT           NOT NULL DEFAULT 0 COMMENT '密码连续输入错误累计次数',
    lock_expire_time  DATETIME      DEFAULT NULL COMMENT '触发错误锁定后的自动解锁截止时间',
    pwd_update_time   DATETIME      DEFAULT NULL COMMENT '最后一次修改密码时间',
    pwd_reset_flag    SMALLINT      NOT NULL DEFAULT 0 COMMENT '强制改密标记（1-需强制改密，0-正常）',
    last_login_ip     VARCHAR(64)   DEFAULT NULL COMMENT '最近一次登录客户端IP',
    last_login_time   DATETIME      DEFAULT NULL COMMENT '最近一次登录时间',
    remark_text       VARCHAR(500)  DEFAULT NULL COMMENT '备注说明',
    deleted_id        BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0-未删除，删除时写入自身id）',
    create_by         BIGINT        DEFAULT NULL COMMENT '创建人用户ID',
    create_time       DATETIME      NOT NULL COMMENT '创建时间',
    update_by         BIGINT        DEFAULT NULL COMMENT '最后更新人用户ID',
    update_time       DATETIME      NOT NULL COMMENT '最后更新时间',
    CONSTRAINT pk_sys_user PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统用户表';

CREATE UNIQUE INDEX uk_sys_user_account ON sys_user (user_account, deleted_id);
CREATE INDEX idx_sys_user_dept ON sys_user (dept_id);

DROP TABLE IF EXISTS sys_role;
CREATE TABLE sys_role (
    id            BIGINT        NOT NULL COMMENT '角色主键ID',
    role_code     VARCHAR(64)   NOT NULL COMMENT '角色唯一编码',
    role_name     VARCHAR(64)   NOT NULL COMMENT '角色名称',
    data_scope    SMALLINT      NOT NULL DEFAULT 1 COMMENT '数据权限范围（1-全部，2-自定义部门，3-本部门及以下，4-仅本部门，5-仅本人）',
    sort_order    INT           NOT NULL DEFAULT 0 COMMENT '显示排序号',
    status_flag   SMALLINT      NOT NULL DEFAULT 1 COMMENT '角色状态（1-启用，0-停用）',
    builtin_flag  SMALLINT      NOT NULL DEFAULT 0 COMMENT '系统内置标记（1-内置不可删，0-自定义）',
    remark_text   VARCHAR(500)  DEFAULT NULL COMMENT '备注说明',
    deleted_id    BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0-未删除，删除时写入自身id）',
    create_by     BIGINT        DEFAULT NULL COMMENT '创建人用户ID',
    create_time   DATETIME      NOT NULL COMMENT '创建时间',
    update_by     BIGINT        DEFAULT NULL COMMENT '最后更新人用户ID',
    update_time   DATETIME      NOT NULL COMMENT '最后更新时间',
    CONSTRAINT pk_sys_role PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统角色表';

CREATE UNIQUE INDEX uk_sys_role_code ON sys_role (role_code, deleted_id);
CREATE UNIQUE INDEX uk_sys_role_name ON sys_role (role_name, deleted_id);

DROP TABLE IF EXISTS sys_menu;
CREATE TABLE sys_menu (
    id              BIGINT        NOT NULL COMMENT '菜单与权限主键ID',
    parent_id       BIGINT        NOT NULL DEFAULT 0 COMMENT '父节点ID（0为顶层目录）',
    menu_name       VARCHAR(64)   NOT NULL COMMENT '菜单或按钮名称',
    menu_type       SMALLINT      NOT NULL COMMENT '资源类型（1-目录，2-页面菜单，3-功能按钮）',
    perm_code       VARCHAR(100)  DEFAULT NULL COMMENT '权限标识码（如 sys:user:create）',
    license_module  VARCHAR(64)   DEFAULT NULL COMMENT '授权模块编码（NULL表示基础必选或继承上级模块）',
    route_path      VARCHAR(200)  DEFAULT NULL COMMENT '前端路由路径或外链地址',
    component_path  VARCHAR(200)  DEFAULT NULL COMMENT '前端视图组件路径（相对 src/views，不含 .vue）',
    icon_name       VARCHAR(64)   DEFAULT NULL COMMENT '图标名称（Element Plus 图标名）',
    visible_flag    SMALLINT      NOT NULL DEFAULT 1 COMMENT '菜单可见性（1-侧边栏显示，0-隐藏）',
    sort_order      INT           NOT NULL DEFAULT 0 COMMENT '显示排序号',
    status_flag     SMALLINT      NOT NULL DEFAULT 1 COMMENT '启用状态（1-启用，0-停用）',
    remark_text     VARCHAR(500)  DEFAULT NULL COMMENT '备注说明',
    create_by       BIGINT        DEFAULT NULL COMMENT '创建人用户ID',
    create_time     DATETIME      NOT NULL COMMENT '创建时间',
    update_by       BIGINT        DEFAULT NULL COMMENT '最后更新人用户ID',
    update_time     DATETIME      NOT NULL COMMENT '最后更新时间',
    CONSTRAINT pk_sys_menu PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统三级菜单与权限资源表';

CREATE INDEX idx_sys_menu_parent ON sys_menu (parent_id);

DROP TABLE IF EXISTS sys_user_role;
CREATE TABLE sys_user_role (
    id           BIGINT    NOT NULL COMMENT '关联主键ID',
    user_id      BIGINT    NOT NULL COMMENT '用户ID',
    role_id      BIGINT    NOT NULL COMMENT '角色ID',
    create_time  DATETIME  NOT NULL COMMENT '绑定时间',
    CONSTRAINT pk_sys_user_role PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户与角色关联表';

CREATE UNIQUE INDEX uk_sys_user_role_pair ON sys_user_role (user_id, role_id);
CREATE INDEX idx_sys_user_role_rid ON sys_user_role (role_id);

DROP TABLE IF EXISTS sys_role_menu;
CREATE TABLE sys_role_menu (
    id           BIGINT    NOT NULL COMMENT '关联主键ID',
    role_id      BIGINT    NOT NULL COMMENT '角色ID',
    menu_id      BIGINT    NOT NULL COMMENT '菜单权限ID',
    create_time  DATETIME  NOT NULL COMMENT '授权时间',
    CONSTRAINT pk_sys_role_menu PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色与菜单权限关联表';

CREATE UNIQUE INDEX uk_sys_role_menu_pair ON sys_role_menu (role_id, menu_id);
CREATE INDEX idx_sys_role_menu_mid ON sys_role_menu (menu_id);

DROP TABLE IF EXISTS sys_role_dept;
CREATE TABLE sys_role_dept (
    id           BIGINT    NOT NULL COMMENT '关联主键ID',
    role_id      BIGINT    NOT NULL COMMENT '角色ID',
    dept_id      BIGINT    NOT NULL COMMENT '部门ID',
    create_time  DATETIME  NOT NULL COMMENT '授权时间',
    CONSTRAINT pk_sys_role_dept PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='角色自定义数据权限部门关联表';

CREATE UNIQUE INDEX uk_sys_role_dept_pair ON sys_role_dept (role_id, dept_id);
CREATE INDEX idx_sys_role_dept_did ON sys_role_dept (dept_id);

DROP TABLE IF EXISTS sys_config;
CREATE TABLE sys_config (
    id            BIGINT        NOT NULL COMMENT '参数主键ID',
    config_key    VARCHAR(100)  NOT NULL COMMENT '参数唯一键名',
    config_name   VARCHAR(100)  NOT NULL COMMENT '参数中文名称',
    config_value  VARCHAR(500)  NOT NULL COMMENT '参数配置值',
    config_group  VARCHAR(64)   NOT NULL DEFAULT 'SYSTEM' COMMENT '参数分组',
    builtin_flag  SMALLINT      NOT NULL DEFAULT 0 COMMENT '内置标记（1-内置不可删，0-自定义）',
    remark_text   VARCHAR(500)  DEFAULT NULL COMMENT '备注说明',
    create_by     BIGINT        DEFAULT NULL COMMENT '创建人用户ID',
    create_time   DATETIME      NOT NULL COMMENT '创建时间',
    update_by     BIGINT        DEFAULT NULL COMMENT '最后更新人用户ID',
    update_time   DATETIME      NOT NULL COMMENT '最后更新时间',
    CONSTRAINT pk_sys_config PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统参数与安全策略配置表';

CREATE UNIQUE INDEX uk_sys_config_key ON sys_config (config_key);

DROP TABLE IF EXISTS sys_dict_type;
CREATE TABLE sys_dict_type (
    id            BIGINT        NOT NULL COMMENT '字典类型主键ID',
    dict_code     VARCHAR(64)   NOT NULL COMMENT '字典类型编码',
    dict_name     VARCHAR(100)  NOT NULL COMMENT '字典类型名称',
    status_flag   SMALLINT      NOT NULL DEFAULT 1 COMMENT '状态（1-启用，0-停用）',
    remark_text   VARCHAR(500)  DEFAULT NULL COMMENT '备注说明',
    deleted_id    BIGINT        NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0-未删除，删除时写入自身id）',
    create_by     BIGINT        DEFAULT NULL COMMENT '创建人用户ID',
    create_time   DATETIME      NOT NULL COMMENT '创建时间',
    update_by     BIGINT        DEFAULT NULL COMMENT '最后更新人用户ID',
    update_time   DATETIME      NOT NULL COMMENT '最后更新时间',
    CONSTRAINT pk_sys_dict_type PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='数据字典类型主表';

CREATE UNIQUE INDEX uk_sys_dict_code ON sys_dict_type (dict_code, deleted_id);

DROP TABLE IF EXISTS sys_dict_item;
CREATE TABLE sys_dict_item (
    id           BIGINT        NOT NULL COMMENT '字典项主键ID',
    dict_code    VARCHAR(64)   NOT NULL COMMENT '字典类型编码',
    item_label   VARCHAR(100)  NOT NULL COMMENT '展示标签',
    item_value   VARCHAR(100)  NOT NULL COMMENT '实际键值',
    tag_style    VARCHAR(32)   DEFAULT 'primary' COMMENT '标签样式',
    sort_order   INT           NOT NULL DEFAULT 0 COMMENT '排序号',
    status_flag  SMALLINT      NOT NULL DEFAULT 1 COMMENT '状态（1-启用，0-停用）',
    remark_text  VARCHAR(500)  DEFAULT NULL COMMENT '备注说明',
    create_by    BIGINT        DEFAULT NULL COMMENT '创建人用户ID',
    create_time  DATETIME      NOT NULL COMMENT '创建时间',
    update_by    BIGINT        DEFAULT NULL COMMENT '最后更新人用户ID',
    update_time  DATETIME      NOT NULL COMMENT '最后更新时间',
    CONSTRAINT pk_sys_dict_item PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='数据字典数据项表';

CREATE INDEX idx_sys_dict_item_code ON sys_dict_item (dict_code);
CREATE UNIQUE INDEX uk_sys_dict_item_code_val ON sys_dict_item (dict_code, item_value);

DROP TABLE IF EXISTS sys_open_app;
CREATE TABLE sys_open_app (
    id                 BIGINT         NOT NULL COMMENT '应用主键ID',
    app_key            VARCHAR(64)    NOT NULL COMMENT '第三方AppKey',
    app_name           VARCHAR(100)   NOT NULL COMMENT '第三方应用名称',
    app_secret_cipher  VARCHAR(256)   NOT NULL COMMENT 'SM4加密存储的AppSecret',
    ip_whitelist       VARCHAR(500)   DEFAULT NULL COMMENT '选填：IP或CIDR白名单',
    perm_codes         VARCHAR(1000)  DEFAULT NULL COMMENT '选填：允许调用的权限码范围',
    rate_limit_qps     INT            DEFAULT NULL COMMENT '选填：每秒限流阈值QPS',
    expire_time        DATETIME       DEFAULT NULL COMMENT '选填：过期时间',
    status_flag        SMALLINT       NOT NULL DEFAULT 1 COMMENT '状态（1-启用，0-停用）',
    remark_text        VARCHAR(500)   DEFAULT NULL COMMENT '备注说明',
    deleted_id         BIGINT         NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0-未删除，删除时写入自身id）',
    create_by          BIGINT         DEFAULT NULL COMMENT '创建人用户ID',
    create_time        DATETIME       NOT NULL COMMENT '创建时间',
    update_by          BIGINT         DEFAULT NULL COMMENT '最后更新人用户ID',
    update_time        DATETIME       NOT NULL COMMENT '最后更新时间',
    CONSTRAINT pk_sys_open_app PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='第三方OpenAPI接入凭证表';

CREATE UNIQUE INDEX uk_sys_open_app_key ON sys_open_app (app_key, deleted_id);

DROP TABLE IF EXISTS sys_oper_audit;
CREATE TABLE sys_oper_audit (
    id              BIGINT         NOT NULL COMMENT '审计记录主键ID',
    trace_id        VARCHAR(64)    DEFAULT NULL COMMENT '全链路追踪码',
    module_title    VARCHAR(64)    NOT NULL COMMENT '业务模块标题',
    action_type     VARCHAR(32)    NOT NULL COMMENT '操作类型',
    http_method     VARCHAR(16)    NOT NULL COMMENT 'HTTP请求方式',
    request_uri     VARCHAR(255)   NOT NULL COMMENT '请求URI',
    oper_user_id    BIGINT         DEFAULT NULL COMMENT '操作人ID',
    oper_user_name  VARCHAR(200)   DEFAULT NULL COMMENT '操作人标识',
    client_ip       VARCHAR(64)    DEFAULT NULL COMMENT '客户端IP',
    request_param   TEXT           DEFAULT NULL COMMENT '脱敏请求参数',
    result_status   SMALLINT       NOT NULL DEFAULT 1 COMMENT '执行状态',
    cost_millis     BIGINT         NOT NULL DEFAULT 0 COMMENT '耗时毫秒数',
    error_msg       VARCHAR(1000)  DEFAULT NULL COMMENT '异常摘要',
    oper_time       DATETIME       NOT NULL COMMENT '操作发生时间',
    CONSTRAINT pk_sys_oper_audit PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统操作审计日志表';

CREATE INDEX idx_oper_audit_time ON sys_oper_audit (oper_time);
CREATE INDEX idx_oper_audit_trace ON sys_oper_audit (trace_id);

DROP TABLE IF EXISTS sys_login_audit;
CREATE TABLE sys_login_audit (
    id             BIGINT        NOT NULL COMMENT '登录日志主键ID',
    trace_id       VARCHAR(64)   DEFAULT NULL COMMENT '追踪码',
    user_account   VARCHAR(64)   NOT NULL COMMENT '登录账号',
    event_type     VARCHAR(32)   NOT NULL COMMENT '事件类型',
    client_ip      VARCHAR(64)   DEFAULT NULL COMMENT '客户端IP',
    user_agent     VARCHAR(500)  DEFAULT NULL COMMENT '浏览器标识',
    result_status  SMALLINT      NOT NULL DEFAULT 1 COMMENT '结果状态',
    detail_msg     VARCHAR(500)  DEFAULT NULL COMMENT '详细说明',
    event_time     DATETIME      NOT NULL COMMENT '发生时间',
    CONSTRAINT pk_sys_login_audit PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户登录安全日志表';

CREATE INDEX idx_login_audit_time ON sys_login_audit (event_time);
CREATE INDEX idx_login_audit_account ON sys_login_audit (user_account);

DROP TABLE IF EXISTS sys_schedule_job;
CREATE TABLE sys_schedule_job (
    id                 BIGINT         NOT NULL COMMENT '定时任务主键ID',
    job_code           VARCHAR(64)    NOT NULL COMMENT '任务唯一编码',
    job_name           VARCHAR(100)   NOT NULL COMMENT '任务名称',
    job_group          VARCHAR(64)    NOT NULL DEFAULT 'DEFAULT' COMMENT '任务分组',
    handler_name       VARCHAR(100)   NOT NULL COMMENT 'Spring Bean处理器名称',
    job_params         VARCHAR(1000)  DEFAULT NULL COMMENT 'JSON动态参数',
    trigger_type       VARCHAR(32)    NOT NULL DEFAULT 'CRON' COMMENT '触发类型',
    cron_expression    VARCHAR(100)   DEFAULT NULL COMMENT 'Cron表达式',
    interval_millis    BIGINT         DEFAULT NULL COMMENT '间隔毫秒数',
    concurrent_flag    SMALLINT       NOT NULL DEFAULT 0 COMMENT '并发控制',
    misfire_policy     SMALLINT       NOT NULL DEFAULT 1 COMMENT '错失补偿策略',
    retry_max_count    INT            NOT NULL DEFAULT 0 COMMENT '失败重试次数',
    job_status         SMALLINT       NOT NULL DEFAULT 1 COMMENT '状态（1-启动加载，0-停用）',
    last_run_time      DATETIME       DEFAULT NULL COMMENT '上次运行时间',
    last_exec_status   SMALLINT       DEFAULT NULL COMMENT '上次执行状态',
    last_cost_millis   BIGINT         DEFAULT NULL COMMENT '上次耗时ms',
    last_error_msg     VARCHAR(500)   DEFAULT NULL COMMENT '上次异常摘要',
    remark_text        VARCHAR(500)   DEFAULT NULL COMMENT '用途说明',
    deleted_id         BIGINT         NOT NULL DEFAULT 0 COMMENT '逻辑删除标识（0-未删除，删除时写入自身id）',
    create_by          BIGINT         DEFAULT NULL COMMENT '创建人用户ID',
    create_time        DATETIME       NOT NULL COMMENT '创建时间',
    update_by          BIGINT         DEFAULT NULL COMMENT '最后更新人用户ID',
    update_time        DATETIME       NOT NULL COMMENT '最后更新时间',
    CONSTRAINT pk_sys_schedule_job PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='通用定时任务管理表';

CREATE UNIQUE INDEX uk_sys_schedule_job_code ON sys_schedule_job (job_code, deleted_id);

DROP TABLE IF EXISTS sys_upgrade_record;
CREATE TABLE sys_upgrade_record (
    id                 BIGINT         NOT NULL COMMENT '主键ID',
    version_no         VARCHAR(64)    NOT NULL COMMENT '目标版本号',
    previous_version   VARCHAR(64)    DEFAULT NULL COMMENT '升级前版本号',
    package_name       VARCHAR(255)   NOT NULL COMMENT '原始包文件名',
    package_path       VARCHAR(500)   NOT NULL COMMENT '落盘路径',
    package_size       BIGINT         NOT NULL DEFAULT 0 COMMENT '包字节大小',
    checksum_alg       VARCHAR(32)    NOT NULL DEFAULT 'SHA-256' COMMENT '校验算法',
    checksum_value     VARCHAR(128)   NOT NULL COMMENT '摘要校验值',
    includes_backend   TINYINT        NOT NULL DEFAULT 0 COMMENT '是否含后端JAR',
    includes_frontend  TINYINT        NOT NULL DEFAULT 0 COMMENT '是否含前端dist',
    includes_sql       TINYINT        NOT NULL DEFAULT 0 COMMENT '是否含增量SQL',
    release_notes      VARCHAR(1000)  DEFAULT NULL COMMENT '版本变更说明',
    upgrade_status     VARCHAR(32)    NOT NULL DEFAULT 'READY' COMMENT '状态',
    backup_dir         VARCHAR(500)   DEFAULT NULL COMMENT '备份快照目录',
    rollback_available TINYINT        NOT NULL DEFAULT 0 COMMENT '是否可回退上一版',
    exec_log           TEXT           DEFAULT NULL COMMENT '执行日志',
    exec_time          DATETIME       DEFAULT NULL COMMENT '执行时间',
    finish_time        DATETIME       DEFAULT NULL COMMENT '完成时间',
    deleted_id         BIGINT         NOT NULL DEFAULT 0 COMMENT '逻辑删除标记',
    create_by          BIGINT         DEFAULT NULL COMMENT '创建人ID',
    create_time        DATETIME       NOT NULL COMMENT '创建时间',
    update_by          BIGINT         DEFAULT NULL COMMENT '更新人ID',
    update_time        DATETIME       NOT NULL COMMENT '更新时间',
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统版本升级包与执行记录表';

CREATE INDEX idx_upgrade_record_time ON sys_upgrade_record (create_time);

-- ============================================================================
-- 第二部分：预置初始化数据（DML）
-- ============================================================================

-- 1. 预置组织部门树（唯一顶级根部门，禁止删除、停用或调整上级，可修改名称）
INSERT INTO sys_dept (
    id, parent_id, ancestors, dept_name, leader_user_id, phone_number, sort_order, status_flag, remark_text,
    deleted_id, create_by, create_time, update_by, update_time
) VALUES
(100, 0, '0', '平台总部', 10001, NULL, 1, 1, '系统唯一顶层组织根节点', 0, 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00');

-- 2. 预置内置用户（密码明文均为 Trust@14723，每账号独立随机盐值经 PBKDF2-HMAC-SM3 200,000 轮生成，pwd_reset_flag=1 首次登录强制改密）
INSERT INTO sys_user (
    id, dept_id, user_account, user_name, password_hash, password_salt, phone_number, email_address,
    status_flag, pwd_error_count, pwd_update_time, pwd_reset_flag, remark_text,
    deleted_id, create_by, create_time, update_by, update_time
) VALUES
(10001, 100, 'admin',    '超级管理员',     '$pbkdf2-sm3$200000$b41af868161b5ba1bd76ed25ef0a40263ea83db4e924a903b9809315c8b13929', 'a1b2c3d4e5f60718293a4b5c6d7e8f90', NULL, NULL, 1, 0, '2026-12-17 00:00:00', 1, '系统内置超级管理员（不可删不可停用，应急兜底）', 0, 10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00'),
(10002, 100, 'sysadmin', '系统管理员',     '$pbkdf2-sm3$200000$6e4b312201a4e34c76648fa81e825ff046e8ad60ced952c9329087d63a1cb398', 'b2c3d4e5f60718293a4b5c6d7e8f90a1', NULL, NULL, 1, 0, '2026-12-17 00:00:00', 1, '三员分立内置系统管理员（不可删不可停用）',     0, 10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00'),
(10003, 100, 'secadmin', '安全保密管理员', '$pbkdf2-sm3$200000$60e50516a437237686a7f5c69ed6937b0bd0c92253e310ef6672a4113de566e6', 'c3d4e5f60718293a4b5c6d7e8f90a1b2', NULL, NULL, 1, 0, '2026-12-17 00:00:00', 1, '三员分立内置安全保密管理员（不可删不可停用）', 0, 10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00'),
(10004, 100, 'audadmin', '安全审计员',     '$pbkdf2-sm3$200000$80f71a2f5d5d4bd657ad0f8b2573bfe0c8d4bc4dd13ba436514532b10c69101b', 'd4e5f60718293a4b5c6d7e8f90a1b2c3', NULL, NULL, 1, 0, '2026-12-17 00:00:00', 1, '三员分立内置安全审计员（不可删不可停用）',     0, 10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00');

-- 3. 预置内置角色（超级管理员 + 三员分立内置角色，builtin_flag=1 均不可删不可停用）
INSERT INTO sys_role (
    id, role_code, role_name, data_scope, sort_order, status_flag, builtin_flag, remark_text,
    deleted_id, create_by, create_time, update_by, update_time
) VALUES
(20001, 'super_admin', '超级管理员',     1, 1, 1, 1, '拥有系统全部菜单、接口及全部门数据权限（免配直通，应急兜底）',           0, 10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00'),
(20002, 'sys_admin',   '系统管理员',     1, 2, 1, 1, '三员分立：负责组织部门、用户基础账号维护、菜单字典、定时任务、升级与监控', 0, 10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00'),
(20003, 'sec_admin',   '安全保密管理员', 1, 3, 1, 1, '三员分立：负责角色权限授权、用户赋权管控、安全策略与第三方凭证管理',       0, 10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00'),
(20004, 'aud_admin',   '安全审计员',     1, 4, 1, 1, '三员分立：独立审阅与导出系统操作审计日志和登录安全日志',                   0, 10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00');

-- 4. 预置三级标准菜单与权限资源树（1-目录 -> 2-页面菜单 -> 3-功能按钮）
INSERT INTO sys_menu (
    id, parent_id, menu_name, menu_type, perm_code, route_path, component_path, icon_name, visible_flag, sort_order, status_flag, remark_text,
    create_by, create_time, update_by, update_time
) VALUES
-- 一级目录：系统核心管理
(30100, 0,     '系统核心管理',   1, 'sys:dir:manage',     '/system',          NULL,                                'Setting',         1, 10, 1, '系统核心管理目录', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
-- 二级页面 + 三级按钮：组织部门管理
(30105, 30100, '组织部门',       2, 'sys:dept:view',      '/system/dept',     'system/dept/DeptManageView',        'OfficeBuilding',  1, 1,  1, '树形组织部门维护', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30106, 30105, '新增部门',       3, 'sys:dept:create',    NULL,               NULL,                                NULL,              1, 1,  1, '新增部门节点',     10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30107, 30105, '编辑部门',       3, 'sys:dept:update',    NULL,               NULL,                                NULL,              1, 2,  1, '修改部门信息',     10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30108, 30105, '删除部门',       3, 'sys:dept:delete',    NULL,               NULL,                                NULL,              1, 3,  1, '删除无子节点的部门', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
-- 二级页面 + 三级按钮：用户管理
(30110, 30100, '用户管理',       2, 'sys:user:view',      '/system/user',     'system/user/UserManageView',        'User',            1, 2,  1, '用户账号维护页面', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30111, 30110, '新增用户',       3, 'sys:user:create',      NULL,               NULL,                                NULL,              1, 1,  1, '创建新用户基础账号', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30112, 30110, '编辑用户',       3, 'sys:user:update',      NULL,               NULL,                                NULL,              1, 2,  1, '修改用户信息与状态', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30113, 30110, '删除用户',       3, 'sys:user:delete',      NULL,               NULL,                                NULL,              1, 3,  1, '逻辑删除用户', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30114, 30110, '重置密码',       3, 'sys:user:reset-pwd',   NULL,               NULL,                                NULL,              1, 4,  1, '管理员重置用户密码', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30115, 30110, '解除锁定',       3, 'sys:user:unlock',      NULL,               NULL,                                NULL,              1, 5,  1, '手动解除密码输错锁定', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30116, 30110, '强制下线',       3, 'sys:user:kick',        NULL,               NULL,                                NULL,              1, 6,  1, '踢出在线会话并推送SSE退登', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30117, 30110, '导出用户',       3, 'sys:user:export',      NULL,               NULL,                                NULL,              1, 7,  1, '导出用户列表Excel', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30118, 30110, '分配用户角色',   3, 'sys:user:assign-role', NULL,               NULL,                                NULL,              1, 8,  1, '新增或编辑用户时分配角色', 10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00'),
-- 二级页面 + 三级按钮：角色与权限
(30120, 30100, '角色与权限',     2, 'sys:role:view',      '/system/role',     'system/role/RoleManageView',        'Lock',            1, 3,  1, '角色、功能权限与数据权限分配', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30121, 30120, '新增角色',       3, 'sys:role:create',    NULL,               NULL,                                NULL,              1, 1,  1, '新建角色', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30122, 30120, '编辑角色',       3, 'sys:role:update',    NULL,               NULL,                                NULL,              1, 2,  1, '修改角色信息与数据范围', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30123, 30120, '删除角色',       3, 'sys:role:delete',    NULL,               NULL,                                NULL,              1, 3,  1, '删除自定义角色', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30124, 30120, '分配权限',       3, 'sys:role:grant',     NULL,               NULL,                                NULL,              1, 4,  1, '勾选保存角色功能与按钮权限', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
-- 二级页面 + 三级按钮：菜单与权限管理
(30125, 30100, '菜单与权限',     2, 'sys:menu:view',      '/system/menu',     'system/menu/MenuManageView',        'Menu',            1, 4,  1, '可视化维护动态菜单路由与按钮权限码', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30126, 30125, '新增菜单',       3, 'sys:menu:create',    NULL,               NULL,                                NULL,              1, 1,  1, '新增目录、菜单或按钮权限', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30127, 30125, '编辑菜单',       3, 'sys:menu:update',    NULL,               NULL,                                NULL,              1, 2,  1, '修改菜单名称、路由、图标或排序', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30128, 30125, '删除菜单',       3, 'sys:menu:delete',    NULL,               NULL,                                NULL,              1, 3,  1, '删除无子节点的菜单或按钮', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
-- 二级页面 + 三级按钮：数据字典
(30130, 30100, '数据字典',       2, 'sys:dict:view',      '/system/dict',     'system/dict/DictManageView',        'Collection',      1, 5,  1, '字典类型与字典项同屏维护', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30131, 30130, '新增字典',       3, 'sys:dict:create',    NULL,               NULL,                                NULL,              1, 1,  1, '新增字典类型或字典项', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30132, 30130, '修改字典',       3, 'sys:dict:update',    NULL,               NULL,                                NULL,              1, 2,  1, '修改字典类型或字典项', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30133, 30130, '删除字典',       3, 'sys:dict:delete',    NULL,               NULL,                                NULL,              1, 3,  1, '删除字典类型或字典项', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
-- 二级页面 + 三级按钮：安全与系统参数
(30140, 30100, '安全与系统参数', 2, 'sys:config:view',    '/system/config',   'system/config/SecurityConfigView',  'Tools',           1, 6,  1, '口令周期/锁定策略/Token有效期配置', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30141, 30140, '修改参数配置',   3, 'sys:config:update',  NULL,               NULL,                                NULL,              1, 1,  1, '保存安全策略与系统参数', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
-- 二级页面 + 三级按钮：第三方应用凭证
(30150, 30100, '第三方应用凭证', 2, 'sys:openapp:view',   '/system/open-app', 'system/openapp/OpenAppManageView',  'Connection',      1, 7,  1, '管理外部系统OpenAPI接入凭证', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30151, 30150, '创建凭证',       3, 'sys:openapp:create', NULL,               NULL,                                NULL,              1, 1,  1, '生成第三方AppKey与AppSecret', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30152, 30150, '修改/启停凭证',  3, 'sys:openapp:update', NULL,               NULL,                                NULL,              1, 2,  1, '修改白名单范围或熔断停用', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30153, 30150, '删除凭证',       3, 'sys:openapp:delete', NULL,               NULL,                                NULL,              1, 3,  1, '删除第三方应用凭证', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
-- 二级页面 + 三级按钮：定时任务监控（受控运维，严禁前端新增或修改handler）
(30160, 30100, '定时任务监控',   2, 'sys:job:view',       '/system/job',      'system/job/JobManageView',          'Timer',           1, 8,  1, '查看固定定时任务快照、调整周期与受控触发', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30161, 30160, '编辑与启停任务', 3, 'sys:job:update',     NULL,               NULL,                                NULL,              1, 1,  1, '调整已有任务周期/参数、启停与重载', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30162, 30160, '手动触发执行',   3, 'sys:job:run',        NULL,               NULL,                                NULL,              1, 2,  1, '手动立即触发已启用任务执行一次', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30170, 30100, '系统升级管理',   2, 'sys:upgrade:view',   '/system/upgrade',  'system/upgrade/UpgradeManageView',  'Upload',          1, 9,  1, '上传平台版本升级包、执行受控升级与单次回退上一版', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30171, 30170, '上传升级包',     3, 'sys:upgrade:upload', NULL,               NULL,                                NULL,              1, 1,  1, '上传并校验升级包文件与摘要', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30172, 30170, '执行系统升级',   3, 'sys:upgrade:exec',   NULL,               NULL,                                NULL,              1, 2,  1, '触发独立脚本备份并执行版本升级', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30173, 30170, '回退上一版',     3, 'sys:upgrade:rollback', NULL,             NULL,                                NULL,              1, 3,  1, '回退最近一次成功升级至上一版本快照', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
-- 二级隐藏授权节点 + 三级按钮：运行监控总览（侧边栏固定工作台入口，此处仅用于角色授权树细粒度赋权）
(30180, 30100, '运行监控总览',   2, 'sys:monitor:view',   '/dashboard',       'dashboard/DashboardView',           'DataBoard',       0, 10, 1, '查看服务器资源、数据库连接池与慢SQL监控', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
-- 一级目录：安全审计中心
(30200, 0,     '安全审计中心',   1, 'sys:dir:audit',      '/audit',           NULL,                                'DocumentChecked', 1, 20, 1, '操作审计与登录日志目录', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30210, 30200, '审计日志查询',   2, 'sys:audit:view',     '/audit/logs',      'audit/AuditLogView',                'Monitor',         1, 1,  1, '操作审计与登录安全日志检索', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(30211, 30210, '导出审计日志',   3, 'sys:audit:export',   NULL,               NULL,                                NULL,              1, 1,  1, '导出操作审计Excel报表', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00');

-- 5. 预置用户角色绑定与三员分立角色菜单授权
INSERT INTO sys_user_role (id, user_id, role_id, create_time) VALUES
(40001, 10001, 20001, '2026-12-17 00:00:00'),
(40002, 10002, 20002, '2026-12-17 00:00:00'),
(40003, 10003, 20003, '2026-12-17 00:00:00'),
(40004, 10004, 20004, '2026-12-17 00:00:00');

INSERT INTO sys_role_menu (id, role_id, menu_id, create_time) VALUES
-- 5.1 系统管理员 (20002 sys_admin)：部门/用户基础维护/菜单/字典/定时任务/系统升级/运行监控
(50100, 20002, 30100, '2026-12-17 00:00:00'),
(50101, 20002, 30105, '2026-12-17 00:00:00'),
(50102, 20002, 30106, '2026-12-17 00:00:00'),
(50103, 20002, 30107, '2026-12-17 00:00:00'),
(50104, 20002, 30108, '2026-12-17 00:00:00'),
(50105, 20002, 30110, '2026-12-17 00:00:00'),
(50106, 20002, 30111, '2026-12-17 00:00:00'),
(50107, 20002, 30112, '2026-12-17 00:00:00'),
(50108, 20002, 30113, '2026-12-17 00:00:00'),
(50109, 20002, 30114, '2026-12-17 00:00:00'),
(50110, 20002, 30115, '2026-12-17 00:00:00'),
(50111, 20002, 30116, '2026-12-17 00:00:00'),
(50112, 20002, 30117, '2026-12-17 00:00:00'),
(50113, 20002, 30125, '2026-12-17 00:00:00'),
(50114, 20002, 30126, '2026-12-17 00:00:00'),
(50115, 20002, 30127, '2026-12-17 00:00:00'),
(50116, 20002, 30128, '2026-12-17 00:00:00'),
(50117, 20002, 30130, '2026-12-17 00:00:00'),
(50118, 20002, 30131, '2026-12-17 00:00:00'),
(50119, 20002, 30132, '2026-12-17 00:00:00'),
(50120, 20002, 30133, '2026-12-17 00:00:00'),
(50121, 20002, 30160, '2026-12-17 00:00:00'),
(50122, 20002, 30161, '2026-12-17 00:00:00'),
(50123, 20002, 30162, '2026-12-17 00:00:00'),
(50124, 20002, 30170, '2026-12-17 00:00:00'),
(50125, 20002, 30171, '2026-12-17 00:00:00'),
(50126, 20002, 30172, '2026-12-17 00:00:00'),
(50127, 20002, 30173, '2026-12-17 00:00:00'),
(50128, 20002, 30180, '2026-12-17 00:00:00'),
-- 5.2 安全保密管理员 (20003 sec_admin)：用户查看与赋权管控/角色与权限/安全与系统参数/第三方应用凭证
(50200, 20003, 30100, '2026-12-17 00:00:00'),
(50201, 20003, 30110, '2026-12-17 00:00:00'),
(50202, 20003, 30112, '2026-12-17 00:00:00'),
(50203, 20003, 30115, '2026-12-17 00:00:00'),
(50204, 20003, 30116, '2026-12-17 00:00:00'),
(50205, 20003, 30120, '2026-12-17 00:00:00'),
(50206, 20003, 30121, '2026-12-17 00:00:00'),
(50207, 20003, 30122, '2026-12-17 00:00:00'),
(50208, 20003, 30123, '2026-12-17 00:00:00'),
(50209, 20003, 30124, '2026-12-17 00:00:00'),
(50210, 20003, 30140, '2026-12-17 00:00:00'),
(50211, 20003, 30141, '2026-12-17 00:00:00'),
(50212, 20003, 30150, '2026-12-17 00:00:00'),
(50213, 20003, 30151, '2026-12-17 00:00:00'),
(50214, 20003, 30152, '2026-12-17 00:00:00'),
(50215, 20003, 30153, '2026-12-17 00:00:00'),
(50216, 20003, 30118, '2026-12-17 00:00:00'),
-- 5.3 安全审计员 (20004 aud_admin)：仅安全审计中心查询与导出
(50300, 20004, 30200, '2026-12-17 00:00:00'),
(50301, 20004, 30210, '2026-12-17 00:00:00'),
(50302, 20004, 30211, '2026-12-17 00:00:00');

-- 6. 预置系统核心安全策略参数（builtin_flag = 1 防止误删，支持页面实时修改数值生效）
INSERT INTO sys_config (
    id, config_key, config_name, config_value, config_group, builtin_flag, remark_text,
    create_by, create_time, update_by, update_time
) VALUES
(60001, 'security.password.cycle_days',      '密码口令有效周期（天）',     '90',                    'SECURITY', 1, '用户密码超过该天数未修改将触发强制改密拦截（设为0表示永不过期）', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(60002, 'security.password.warn_days',       '密码临期提前预警天数',       '7',                     'SECURITY', 1, '距离密码过期不足该天数时，登录成功后自动弹出右下角预警提醒',     10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(60003, 'security.password.max_retry_count', '密码连续输错锁定次数',       '5',                     'SECURITY', 1, '连续输入错误密码达到该次数后自动锁定账号',                       10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(60004, 'security.password.lock_minutes',    '密码错误锁定持续时间（分钟）', '15',                   'SECURITY', 1, '触发密码错误锁定后的自动解锁等待分钟数',                         10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(60005, 'security.token.expire_minutes',          '单Token空闲有效时长（分钟）',     '30',                    'SECURITY', 1, '无操作最大空闲有效时长，超时后端主动通过SSE推送通知退出',             10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(60011, 'security.token.absolute_expire_minutes', '单Token绝对最大在线时长（分钟）', '720',                   'SECURITY', 1, '无论是否持续操作，距登录起满该时长强制重新认证（设为0表示不限制）',   10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(60006, 'security.token.idle_renewal',       '活跃操作自动顺延Token开关',  'true',                  'SECURITY', 1, 'true-有业务请求时自动顺延有效期；false-按登录起固定时长绝对过期', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(60008, 'security.token.single_login',       '同账号仅允许单处登录开关',  'false',                 'SECURITY', 1, 'true-开启单端互踢(新登录自动踢出旧会话并SSE提醒)；false-允许多端/多IP同时在线', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(60007, 'system.site.name',                  '系统平台展示名称',           '可信管理平台',            'SYSTEM',   1, '管理后台左上角与登录页展示标题',                                 10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00'),
(60009, 'security.password.default_init',    '新建用户默认初始密码',       'Trust@14723',            'SECURITY', 1, '新增用户选择默认初始密码时使用，首次登录仍强制改密',               10001, '2026-12-17 00:00:00', 10001, '2026-12-17 00:00:00'),
(60010, 'system.app.version',                '当前系统版本号',             '1.0.0.0',                'SYSTEM',   1, '当前平台运行版本号（由系统升级管理自动同步更新）',                 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00');

-- 7. 预置常用基础数据字典
INSERT INTO sys_dict_type (
    id, dict_code, dict_name, status_flag, remark_text, deleted_id, create_by, create_time, update_by, update_time
) VALUES
(70001, 'sys_common_status', '通用启停状态', 1, '全站通用启用/停用状态字典',           0, 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(70002, 'sys_exec_result',   '执行结果状态', 1, '审计日志与定时任务执行成功/失败状态', 0, 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(70003, 'sys_audit_action',  '审计操作类型', 1, '操作审计动作分类字典',                0, 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(70004, 'sys_login_event',   '登录安全事件', 1, '登录、锁定、超时及退登安全事件字典',  0, 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00');

INSERT INTO sys_dict_item (
    id, dict_code, item_label, item_value, tag_style, sort_order, status_flag, remark_text,
    create_by, create_time, update_by, update_time
) VALUES
(71001, 'sys_common_status', '正常启用',   '1',       'success', 1, 1, '启用状态',             10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71002, 'sys_common_status', '已停用',     '0',       'danger',  2, 1, '停用状态',             10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71003, 'sys_exec_result',   '成功',       '1',       'success', 1, 1, '执行成功',             10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71004, 'sys_exec_result',   '失败',       '0',       'danger',  2, 1, '执行异常或失败',       10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71005, 'sys_audit_action',  '新增',       'CREATE',  'primary', 1, 1, '新增记录',             10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71006, 'sys_audit_action',  '修改',       'UPDATE',  'warning', 2, 1, '更新记录',             10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71007, 'sys_audit_action',  '删除',       'DELETE',  'danger',  3, 1, '删除记录',             10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71008, 'sys_audit_action',  '权限授权',   'GRANT',   'success', 4, 1, '分配角色或权限',       10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71009, 'sys_audit_action',  '数据导出',   'EXPORT',  'info',    5, 1, '导出报表数据',         10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71010, 'sys_audit_action',  '第三方调用',   'OPENAPI',         'primary', 6, 1, '外部系统OpenAPI访问',    10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71011, 'sys_login_event',   '登录成功',     'LOGIN_OK',        'success', 1, 1, '认证通过签发会话',       10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71012, 'sys_login_event',   '密码错误',     'PWD_ERR',         'danger',  2, 1, '账号或密码校验失败',     10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71013, 'sys_login_event',   '触发账号锁定', 'ACCOUNT_LOCKED',  'danger',  3, 1, '连续输错密码达到阈值',   10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71014, 'sys_login_event',   '验证码错误',   'CAPTCHA_FAIL',    'warning', 4, 1, '图形验证码校验未通过',   10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71015, 'sys_login_event',   '锁定期拦截',   'LOCKED_REJECT',   'warning', 5, 1, '账号处于锁定期内被拒绝', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71016, 'sys_login_event',   '停用账号拦截', 'DISABLED_BLOCK',  'danger',  6, 1, '尝试登录已停用账号',     10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71017, 'sys_login_event',   '会话超时退出', 'SESSION_EXPIRED', 'info',    7, 1, '空闲或绝对时长到期退登', 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00'),
(71018, 'sys_login_event',   '主动退出登录', 'LOGOUT',          'info',    8, 1, '用户手动注销退出',       10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00');

-- 8. 预置通用定时任务（启动时自动装配所有 job_status = 1 的任务）
INSERT INTO sys_schedule_job (
    id, job_code, job_name, job_group, handler_name, job_params,
    trigger_type, cron_expression, interval_millis, concurrent_flag, misfire_policy, retry_max_count,
    job_status, remark_text, deleted_id, create_by, create_time, update_by, update_time
) VALUES
(90001, 'audit_log_clean_job', '历史审计日志定期自动清理任务', 'SYSTEM', 'auditLogCleanTask', '{"retainDays": 90}', 'CRON', '0 30 2 * * ?', NULL, 0, 1, 1, 1, '每日凌晨02:30自动清理超过保留天数的操作审计与登录日志，防止单表无限膨胀', 0, 10001, '2026-11-29 20:00:00', 10001, '2026-11-29 20:00:00');
