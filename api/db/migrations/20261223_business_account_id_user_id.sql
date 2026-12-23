-- 业务表增加 account_id / user_id，业务查询改走这两列
--
-- 背景：wx_account 主键已是 account_id、wx_user 主键已是 user_id
-- （20261223_pk_account_id_user_id.sql）。这一步把业务表也挂到这两个主键上。
--
-- appid / openid 列全部保留：调微信接口要用，日志排查也要用。写入时两边同时写，
-- 读取（筛选、关联）改用 account_id / user_id。
--
-- 列名说明：
--   wx_msg_read.user_id 早已被占用（运营的 sys_user.user_id），粉丝列叫 fan_user_id
--   wx_template_msg_log.touser 是 openid，对应列叫 user_id
--   mqtt_forward_rule.target_openids 对应 target_user_ids（JSON 数组）
--   wx_notify_channel.recipient_value（recipient_type=openid 时是 openid 列表）
--     对应 recipient_user_ids（逗号分隔）
--
-- wx_mini_user 不动：代码已不再读写它（门户用户并入 wx_user，见 WxMiniAuthService）。
--
-- 可重复执行：加列/加索引带 IF NOT EXISTS，回填只填 NULL。
-- 部署顺序：先跑本脚本，新版本上线后再跑一次，把切换窗口里旧代码写入的行补上。

-- ========== 加列 ==========

ALTER TABLE `wx_user`
  ADD COLUMN IF NOT EXISTS `account_id` char(18) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD KEY IF NOT EXISTS `idx_account_id` (`account_id`);

ALTER TABLE `wx_msg`
  ADD COLUMN IF NOT EXISTS `account_id` char(18) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD COLUMN IF NOT EXISTS `user_id` char(18) DEFAULT NULL COMMENT '粉丝 wx_user.user_id' AFTER `openid`,
  ADD KEY IF NOT EXISTS `idx_account_user_id` (`account_id`, `user_id`, `id`);

ALTER TABLE `wx_msg_session`
  ADD COLUMN IF NOT EXISTS `account_id` char(18) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD COLUMN IF NOT EXISTS `user_id` char(18) DEFAULT NULL COMMENT '粉丝 wx_user.user_id' AFTER `openid`,
  ADD UNIQUE KEY IF NOT EXISTS `uk_account_user` (`account_id`, `user_id`),
  ADD KEY IF NOT EXISTS `idx_account_lastmsg` (`account_id`, `last_msg_time`);

ALTER TABLE `wx_msg_read`
  ADD COLUMN IF NOT EXISTS `account_id` char(18) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD COLUMN IF NOT EXISTS `fan_user_id` char(18) DEFAULT NULL COMMENT '粉丝 wx_user.user_id（user_id 列是运营 sys_user.user_id）' AFTER `openid`,
  ADD UNIQUE KEY IF NOT EXISTS `uk_account_fan_user` (`account_id`, `fan_user_id`, `user_id`);

ALTER TABLE `wx_msg_reply_rule`
  ADD COLUMN IF NOT EXISTS `account_id` char(18) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD KEY IF NOT EXISTS `idx_account_id` (`account_id`);

ALTER TABLE `wx_msg_template`
  ADD COLUMN IF NOT EXISTS `account_id` char(18) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD KEY IF NOT EXISTS `idx_account_id` (`account_id`);

ALTER TABLE `wx_template_msg_log`
  ADD COLUMN IF NOT EXISTS `account_id` char(18) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD COLUMN IF NOT EXISTS `user_id` char(18) DEFAULT NULL COMMENT '接收粉丝 wx_user.user_id（touser 是 openid）' AFTER `touser`,
  ADD KEY IF NOT EXISTS `idx_account_id` (`account_id`),
  ADD KEY IF NOT EXISTS `idx_account_batch` (`account_id`, `batch_id`);

ALTER TABLE `wx_qr_code`
  ADD COLUMN IF NOT EXISTS `account_id` char(18) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD KEY IF NOT EXISTS `idx_account_id` (`account_id`);

ALTER TABLE `wx_notify_channel`
  ADD COLUMN IF NOT EXISTS `account_id` varchar(64) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD COLUMN IF NOT EXISTS `recipient_user_ids` varchar(512) DEFAULT NULL COMMENT 'recipient_type=openid 时的收件粉丝 wx_user.user_id，逗号分隔' AFTER `recipient_value`,
  ADD KEY IF NOT EXISTS `idx_account_id` (`account_id`);

ALTER TABLE `wx_notify_log`
  ADD COLUMN IF NOT EXISTS `account_id` varchar(64) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD KEY IF NOT EXISTS `idx_account_code_id` (`account_id`, `channel_code`, `id`);

ALTER TABLE `wx_push_batch`
  ADD COLUMN IF NOT EXISTS `account_id` varchar(64) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD KEY IF NOT EXISTS `idx_account_create` (`account_id`, `create_time`);

ALTER TABLE `mqtt_subscription`
  ADD COLUMN IF NOT EXISTS `account_id` varchar(64) DEFAULT NULL COMMENT '所属公众号 wx_account.account_id' AFTER `appid`,
  ADD KEY IF NOT EXISTS `idx_account_id` (`account_id`);

ALTER TABLE `mqtt_forward_rule`
  ADD COLUMN IF NOT EXISTS `target_user_ids` longtext DEFAULT NULL
    COMMENT '转发目标粉丝 wx_user.user_id 的 JSON 数组（target_openids 的 user_id 版）'
    CHECK (`target_user_ids` IS NULL OR json_valid(`target_user_ids`)) AFTER `target_openids`;

ALTER TABLE `sys_user_wx_account`
  ADD COLUMN IF NOT EXISTS `account_id` char(18) DEFAULT NULL COMMENT '可访问的公众号 wx_account.account_id' AFTER `appid`,
  ADD KEY IF NOT EXISTS `idx_account_id` (`account_id`);

-- ========== 回填 account_id（按 appid） ==========

UPDATE `wx_user` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_msg` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_msg_session` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_msg_read` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_msg_reply_rule` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_msg_template` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_template_msg_log` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_qr_code` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_notify_channel` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_notify_log` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `wx_push_batch` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `mqtt_subscription` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;
UPDATE `sys_user_wx_account` t JOIN `wx_account` a ON a.appid = t.appid SET t.account_id = a.account_id WHERE t.account_id IS NULL;

-- ========== 回填 user_id（按 openid） ==========

UPDATE `wx_msg` t JOIN `wx_user` u ON u.openid = t.openid SET t.user_id = u.user_id WHERE t.user_id IS NULL;
UPDATE `wx_msg_session` t JOIN `wx_user` u ON u.openid = t.openid SET t.user_id = u.user_id WHERE t.user_id IS NULL;
UPDATE `wx_msg_read` t JOIN `wx_user` u ON u.openid = t.openid SET t.fan_user_id = u.user_id WHERE t.fan_user_id IS NULL;
UPDATE `wx_template_msg_log` t JOIN `wx_user` u ON u.openid = t.touser SET t.user_id = u.user_id WHERE t.user_id IS NULL;

-- MQTT 转发目标：openid 数组 → user_id 数组。查不到粉丝的 openid 丢弃
-- （上线前核对过，存量全部能对上）
UPDATE `mqtt_forward_rule` r
SET r.target_user_ids = COALESCE((
    SELECT JSON_ARRAYAGG(u.user_id)
    FROM JSON_TABLE(r.target_openids, '$[*]' COLUMNS (openid VARCHAR(64) PATH '$')) jt
    JOIN `wx_user` u ON u.openid = jt.openid
  ), '[]')
WHERE r.target_user_ids IS NULL AND r.target_openids IS NOT NULL AND json_valid(r.target_openids);

-- 通知通道「指定粉丝」：逗号分隔的 openid → 逗号分隔的 user_id。
-- 先把中文逗号、空白统一成英文逗号，再拼成 JSON 数组展开
UPDATE `wx_notify_channel` c
SET c.recipient_user_ids = (
    SELECT GROUP_CONCAT(u.user_id ORDER BY jt.ord SEPARATOR ',')
    FROM JSON_TABLE(
      CONCAT('["', REPLACE(REGEXP_REPLACE(TRIM(c.recipient_value), '[，\\s]+', ','), ',', '","'), '"]'),
      '$[*]' COLUMNS (ord FOR ORDINALITY, openid VARCHAR(64) PATH '$')) jt
    JOIN `wx_user` u ON u.openid = jt.openid
  )
WHERE c.recipient_type = 'openid' AND c.recipient_user_ids IS NULL
  AND c.recipient_value IS NOT NULL AND c.recipient_value <> '';
