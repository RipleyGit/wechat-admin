-- 配置类业务表的 appid 改为可空，为停写 appid 做准备
--
-- 依赖 20261225_unique_keys_account_id.sql（唯一键已切到 account_id）。
-- 代码已不再读这些表的 appid（筛选、关联、调微信接口都走 account_id），
-- 下一步停写；列是 NOT NULL 的话停写后插入会直接报错，所以先放开。
--
-- 部署顺序：先在生产执行本脚本，再部署停写 appid 的代码。
--
-- 范围：配置/状态类表。日志类表（wx_msg、wx_template_msg_log、wx_notify_log、
-- wx_push_batch）继续写 appid，排查问题时直接可看，不在本次范围。
-- sys_user_wx_account 的主键是 (user_id, appid)，主键列不能为空，要先换主键，单独处理。
--
-- 类型、字符集、注释与原定义一致，只把 NOT NULL 改成 NULL DEFAULT NULL。
-- 可重复执行（MODIFY 到同一定义是幂等的）。

ALTER TABLE `wx_user`
  MODIFY COLUMN `appid` char(20) CHARACTER SET utf8 NULL DEFAULT NULL COMMENT 'appid';

ALTER TABLE `wx_msg_reply_rule`
  MODIFY COLUMN `appid` char(20) CHARACTER SET utf8mb4 NULL DEFAULT NULL COMMENT 'appid';

ALTER TABLE `wx_msg_template`
  MODIFY COLUMN `appid` char(20) CHARACTER SET utf8 NULL DEFAULT NULL COMMENT 'appid';

ALTER TABLE `wx_qr_code`
  MODIFY COLUMN `appid` char(20) CHARACTER SET utf8 NULL DEFAULT NULL COMMENT 'appid';

ALTER TABLE `wx_msg_session`
  MODIFY COLUMN `appid` char(20) NULL DEFAULT NULL;

ALTER TABLE `wx_msg_read`
  MODIFY COLUMN `appid` char(20) NULL DEFAULT NULL;

ALTER TABLE `wx_notify_channel`
  MODIFY COLUMN `appid` varchar(64) NULL DEFAULT NULL;

ALTER TABLE `mqtt_subscription`
  MODIFY COLUMN `appid` varchar(64) NULL DEFAULT NULL COMMENT '公众号 appid，创建时默认带入，发客服消息用这个号';
