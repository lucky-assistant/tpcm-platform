-- ============================================================================
-- MySQL 8.0+ / MariaDB 10.6+ 存量库幂等增量迁移脚本：
--   sys_dict_type 与 sys_upgrade_record 改为物理删除（移除 deleted_id 列）
-- 说明：
--   1. 执行前建议备份相关两表；
--   2. 脚本通过 information_schema 动态判断，幂等安全，可重复执行。
-- ============================================================================

-- 1. sys_dict_type：清理历史逻辑删除行
SET @has_dict_del := (
    SELECT COUNT(*)
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'sys_dict_type'
      AND column_name = 'deleted_id'
);

SET @sql_stmt := IF(@has_dict_del > 0,
    'DELETE FROM sys_dict_type WHERE deleted_id <> 0',
    'SELECT 1');
PREPARE stmt FROM @sql_stmt;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 若存在联合唯一索引 uk_sys_dict_code，重建为仅 (dict_code)
SET @has_dict_idx := (
    SELECT COUNT(*)
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'sys_dict_type'
      AND index_name = 'uk_sys_dict_code'
);

SET @sql_stmt := IF(@has_dict_del > 0 AND @has_dict_idx > 0,
    'ALTER TABLE sys_dict_type DROP INDEX uk_sys_dict_code',
    'SELECT 1');
PREPARE stmt FROM @sql_stmt;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_dict_idx_after := (
    SELECT COUNT(*)
    FROM information_schema.statistics
    WHERE table_schema = DATABASE()
      AND table_name = 'sys_dict_type'
      AND index_name = 'uk_sys_dict_code'
);

SET @sql_stmt := IF(@has_dict_idx_after = 0,
    'CREATE UNIQUE INDEX uk_sys_dict_code ON sys_dict_type (dict_code)',
    'SELECT 1');
PREPARE stmt FROM @sql_stmt;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql_stmt := IF(@has_dict_del > 0,
    'ALTER TABLE sys_dict_type DROP COLUMN deleted_id',
    'SELECT 1');
PREPARE stmt FROM @sql_stmt;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2. sys_upgrade_record：清理历史逻辑删除行并删除 deleted_id 列
SET @has_upg_del := (
    SELECT COUNT(*)
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'sys_upgrade_record'
      AND column_name = 'deleted_id'
);

SET @sql_stmt := IF(@has_upg_del > 0,
    'DELETE FROM sys_upgrade_record WHERE deleted_id <> 0',
    'SELECT 1');
PREPARE stmt FROM @sql_stmt;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql_stmt := IF(@has_upg_del > 0,
    'ALTER TABLE sys_upgrade_record DROP COLUMN deleted_id',
    'SELECT 1');
PREPARE stmt FROM @sql_stmt;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
