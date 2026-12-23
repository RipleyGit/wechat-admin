-- 业务表的唯一约束从 appid / openid 换到 account_id / user_id
--
-- 依赖 20261223_business_account_id_user_id.sql（列已加、已回填）。
-- 这是去掉业务表 appid 列的第一步：唯一键不再挂在 appid 上，以后删列时约束不会跟着丢。
--
--   wx_push_batch     uk_appid_client_msg_id → uk_account_client_msg_id  推送幂等
--   wx_msg_template   uk_appid_template_id   → uk_account_template_id    模板同步防重
--   wx_notify_channel uk_appid_code          → uk_account_code           通道编码在公众号内唯一
--   wx_msg_session    uk_appid_openid        → uk_account_user（已存在）
--   wx_msg_read       uk_appid_openid_user   → uk_account_fan_user（已存在）
--
-- account_id 与 appid 在 wx_account 里一一对应，所以换键不会冒出新的重复行。
-- 先建新键再删旧键，中间任何时刻都有唯一约束。
--
-- MySQL 唯一索引允许多个 NULL：account_id / user_id 为空的行不受新键约束。
-- 当前代码写入时都带 account_id / user_id；存量空值在这里再回填一次。
-- wx_msg_session / wx_msg_read 的 upsert 曾靠旧键找到 user_id 为空的老行补齐，
-- 所以这两张表还有空值时不删旧键，脚本报错退出，处理完再重跑。
--
-- 可重复执行。

-- ========== 回填残留空值（只填 NULL） ==========

UPDATE `wx_push_batch` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_msg_template` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_notify_channel` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_msg_session` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_msg_read` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_msg_session` t JOIN `wx_user` u ON u.openid = t.openid SET t.user_id = u.user_id WHERE t.user_id IS NULL;
UPDATE `wx_msg_read` t JOIN `wx_user` u ON u.openid = t.openid SET t.fan_user_id = u.user_id WHERE t.fan_user_id IS NULL;

-- ========== 新唯一键 ==========

CREATE UNIQUE INDEX IF NOT EXISTS `uk_account_client_msg_id` ON `wx_push_batch` (`account_id`, `client_msg_id`);
CREATE UNIQUE INDEX IF NOT EXISTS `uk_account_template_id` ON `wx_msg_template` (`account_id`, `template_id`);
CREATE UNIQUE INDEX IF NOT EXISTS `uk_account_code` ON `wx_notify_channel` (`account_id`, `code`);

-- ========== 删旧唯一键 ==========

DROP INDEX IF EXISTS `uk_appid_client_msg_id` ON `wx_push_batch`;
DROP INDEX IF EXISTS `uk_appid_template_id` ON `wx_msg_template`;
DROP INDEX IF EXISTS `uk_appid_code` ON `wx_notify_channel`;

DROP PROCEDURE IF EXISTS _drop_session_read_appid_uk;
DELIMITER $$
CREATE PROCEDURE _drop_session_read_appid_uk()
BEGIN
  IF EXISTS (SELECT 1 FROM `wx_msg_session` WHERE account_id IS NULL OR user_id IS NULL) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'wx_msg_session 还有 account_id/user_id 为空的行，未删 uk_appid_openid。查 appid/openid 是否在 wx_account/wx_user 里，处理后重跑本脚本';
  END IF;
  IF EXISTS (SELECT 1 FROM `wx_msg_read` WHERE account_id IS NULL OR fan_user_id IS NULL) THEN
    SIGNAL SQLSTATE '45000'
      SET MESSAGE_TEXT = 'wx_msg_read 还有 account_id/fan_user_id 为空的行，未删 uk_appid_openid_user。查 appid/openid 是否在 wx_account/wx_user 里，处理后重跑本脚本';
  END IF;

  -- 兜底：20261223 脚本没跑过时新键不存在，先补上
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wx_msg_session' AND INDEX_NAME = 'uk_account_user'
  ) THEN
    ALTER TABLE `wx_msg_session` ADD UNIQUE KEY `uk_account_user` (`account_id`, `user_id`);
  END IF;
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wx_msg_read' AND INDEX_NAME = 'uk_account_fan_user'
  ) THEN
    ALTER TABLE `wx_msg_read` ADD UNIQUE KEY `uk_account_fan_user` (`account_id`, `fan_user_id`, `user_id`);
  END IF;

  IF EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wx_msg_session' AND INDEX_NAME = 'uk_appid_openid'
  ) THEN
    ALTER TABLE `wx_msg_session` DROP INDEX `uk_appid_openid`;
  END IF;
  IF EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wx_msg_read' AND INDEX_NAME = 'uk_appid_openid_user'
  ) THEN
    ALTER TABLE `wx_msg_read` DROP INDEX `uk_appid_openid_user`;
  END IF;
END$$
DELIMITER ;
CALL _drop_session_read_appid_uk();
DROP PROCEDURE IF EXISTS _drop_session_read_appid_uk;
