-- ============================================================================
-- MySQL 8.0+ / MariaDB 10.6+ 前置建库、建用户与授权脚本（需使用 root 账号执行）
-- 使用顺序：
--   1. 使用 root 执行本脚本创建业务数据库与专用账号；
--   2. 切换至业务库 actrust_db 后执行 init_mysql.sql 完成建表与基础数据初始化。
-- ============================================================================

CREATE DATABASE IF NOT EXISTS `actrust_db`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

CREATE USER IF NOT EXISTS 'actrust'@'%' IDENTIFIED BY 'TrustDB@15793';
ALTER USER 'actrust'@'%' IDENTIFIED BY 'TrustDB@15793';

GRANT ALL PRIVILEGES ON `actrust_db`.* TO 'actrust'@'%';

FLUSH PRIVILEGES;
