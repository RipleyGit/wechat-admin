-- wx_account 增加 account_id（18 位 UUID 短码）
-- wx_user 增加 user_id（18 位 UUID 短码）
--
-- 两个 ID 都是对外暴露的业务标识，替代 appid / openid 在接口和前端中的直接使用，
-- 避免把微信分配的敏感标识泄露给第三方。appid / openid 保留，内部逻辑继续用。
--
-- 18 位取 UUID 去掉横线后的前 18 个字符，碰撞概率极低（72bit 熵，2^36 ≈ 687 亿次
-- 插入后才有 50% 碰撞概率），且有唯一索引兜底。
--
-- 可重复执行。

-- ========== wx_account ==========

ALTER TABLE `wx_account`
  ADD COLUMN IF NOT EXISTS `account_id` char(18) DEFAULT NULL
    COMMENT '对外业务标识，18 位 UUID 短码，替代 appid 对外暴露';

-- 回填存量数据
UPDATE `wx_account`
SET `account_id` = LEFT(REPLACE(UUID(), '-', ''), 18)
WHERE `account_id` IS NULL OR `account_id` = '';

-- 改为 NOT NULL + 唯一索引（存量回填后才能加约束）
ALTER TABLE `wx_account`
  MODIFY COLUMN `account_id` char(18) NOT NULL
    COMMENT '对外业务标识，18 位 UUID 短码，替代 appid 对外暴露';

-- MariaDB 不支持 CREATE UNIQUE INDEX IF NOT EXISTS，用存储过程绕过
DROP PROCEDURE IF EXISTS _add_uk_account_id;
DELIMITER $$
CREATE PROCEDURE _add_uk_account_id()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'wx_account'
      AND INDEX_NAME = 'uk_account_id'
  ) THEN
    ALTER TABLE `wx_account` ADD UNIQUE KEY `uk_account_id` (`account_id`);
  END IF;
END$$
DELIMITER ;
CALL _add_uk_account_id();
DROP PROCEDURE IF EXISTS _add_uk_account_id;

-- ========== wx_user ==========

ALTER TABLE `wx_user`
  ADD COLUMN IF NOT EXISTS `user_id` char(18) DEFAULT NULL
    COMMENT '对外业务标识，18 位 UUID 短码，替代 openid 对外暴露';

-- 回填存量数据
UPDATE `wx_user`
SET `user_id` = LEFT(REPLACE(UUID(), '-', ''), 18)
WHERE `user_id` IS NULL OR `user_id` = '';

-- 改为 NOT NULL + 唯一索引
ALTER TABLE `wx_user`
  MODIFY COLUMN `user_id` char(18) NOT NULL
    COMMENT '对外业务标识，18 位 UUID 短码，替代 openid 对外暴露';

DROP PROCEDURE IF EXISTS _add_uk_user_id;
DELIMITER $$
CREATE PROCEDURE _add_uk_user_id()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'wx_user'
      AND INDEX_NAME = 'uk_user_id'
  ) THEN
    ALTER TABLE `wx_user` ADD UNIQUE KEY `uk_user_id` (`user_id`);
  END IF;
END$$
DELIMITER ;
CALL _add_uk_user_id();
DROP PROCEDURE IF EXISTS _add_uk_user_id;
