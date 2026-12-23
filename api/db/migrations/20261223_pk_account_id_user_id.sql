-- 主键切换：wx_account 主键 appid → account_id，wx_user 主键 openid → user_id
--
-- 依赖 20261223_add_account_id_user_id.sql（列已加、已回填、NOT NULL）。
-- appid / openid 降为唯一键 uk_appid / uk_openid，原来按它们查询的 SQL 照常走索引。
-- 原 uk_account_id / uk_user_id 与新主键重复，一并删除。
-- 库里没有外键引用这两张表（information_schema.KEY_COLUMN_USAGE 已确认）。
--
-- 兼容性：旧代码按 @TableId 生成 WHERE appid=? / openid=?，换主键后仍走唯一索引，
-- 所以先跑脚本、后部署代码不会中断服务。
--
-- 可重复执行。

DROP PROCEDURE IF EXISTS _swap_pk_account_user;
DELIMITER $$
CREATE PROCEDURE _swap_pk_account_user()
BEGIN
  -- ========== wx_account ==========
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wx_account'
      AND INDEX_NAME = 'PRIMARY' AND COLUMN_NAME = 'account_id'
  ) THEN
    ALTER TABLE `wx_account`
      ADD UNIQUE KEY `uk_appid` (`appid`),
      DROP PRIMARY KEY,
      ADD PRIMARY KEY (`account_id`);
  END IF;
  IF EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wx_account' AND INDEX_NAME = 'uk_account_id'
  ) THEN
    ALTER TABLE `wx_account` DROP INDEX `uk_account_id`;
  END IF;

  -- ========== wx_user ==========
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wx_user'
      AND INDEX_NAME = 'PRIMARY' AND COLUMN_NAME = 'user_id'
  ) THEN
    ALTER TABLE `wx_user`
      ADD UNIQUE KEY `uk_openid` (`openid`),
      DROP PRIMARY KEY,
      ADD PRIMARY KEY (`user_id`);
  END IF;
  IF EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wx_user' AND INDEX_NAME = 'uk_user_id'
  ) THEN
    ALTER TABLE `wx_user` DROP INDEX `uk_user_id`;
  END IF;
END$$
DELIMITER ;
CALL _swap_pk_account_user();
DROP PROCEDURE IF EXISTS _swap_pk_account_user;
