-- ============================================================================
-- PostgreSQL 14+ 存量库幂等增量迁移脚本：
--   sys_dict_type 与 sys_upgrade_record 改为物理删除（移除 deleted_id 列）
-- 说明：
--   1. 执行前建议备份相关两表；
--   2. 脚本幂等，可重复执行，不使用任何数据库时间内置函数。
-- ============================================================================

DO $$
BEGIN
    -- 1. sys_dict_type：清理历史逻辑删除僵尸行 -> 重建单列唯一索引 -> 删除 deleted_id
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = current_schema()
          AND table_name = 'sys_dict_type'
          AND column_name = 'deleted_id'
    ) THEN
        DELETE FROM sys_dict_type WHERE deleted_id <> 0;
        DROP INDEX IF EXISTS uk_sys_dict_code;
        CREATE UNIQUE INDEX uk_sys_dict_code ON sys_dict_type (dict_code);
        ALTER TABLE sys_dict_type DROP COLUMN deleted_id;
    END IF;

    -- 2. sys_upgrade_record：清理历史逻辑删除僵尸行 -> 删除 deleted_id
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = current_schema()
          AND table_name = 'sys_upgrade_record'
          AND column_name = 'deleted_id'
    ) THEN
        DELETE FROM sys_upgrade_record WHERE deleted_id <> 0;
        ALTER TABLE sys_upgrade_record DROP COLUMN deleted_id;
    END IF;
END $$;
