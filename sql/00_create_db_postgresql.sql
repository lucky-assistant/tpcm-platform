-- ============================================================================
-- PostgreSQL 15+ / 人大金仓 前置建用户、建库与授权脚本（需使用 postgres 超管执行）
-- 使用顺序：
--   1. 使用 postgres 连接默认维护库执行本脚本：
--      psql -U postgres -d postgres -f 00_create_db_postgresql.sql
--   2. 切换至业务库 actrust_db 执行 init_postgresql.sql 完成建表与基础数据初始化：
--      psql -U actrust -d actrust_db -f init_postgresql.sql
-- ============================================================================

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'actrust') THEN
        CREATE ROLE actrust WITH LOGIN PASSWORD 'TrustDB@15793';
    ELSE
        ALTER ROLE actrust WITH PASSWORD 'TrustDB@15793';
    END IF;
END
$$;

-- 注意：CREATE DATABASE 不能放在事务块中；若数据库已存在请跳过下一行
CREATE DATABASE actrust_db
    WITH OWNER = actrust
         ENCODING = 'UTF8'
         TEMPLATE = template0;

GRANT ALL PRIVILEGES ON DATABASE actrust_db TO actrust;
