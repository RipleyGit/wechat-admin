-- 商户微信绑定（pco-mgr/docs/商户微信绑定方案.md 4.1、4.2）
--
-- 1. wx_account 加扫码回调域名白名单 scan_callback_hosts。
--    POST /wx/scan/qrcode 的 callbackUrl 主机名必须命中它，为空一律拒绝。
--    生产要在运营台「选择工作公众号 → 配置 → 回调域名白名单」填 pco.bleem.site。
--
-- 2. sys_client_user_auth.user_id 从小程序 openid 改为 wx_user.user_id。
--    扫服务号码开通应用时这个人可能还没关联小程序，没有小程序 openid 可记。
--    这里把能对上 wx_user.mini_openid 的存量行改挂到粉丝 user_id。
--    对不上的（迁移时还没关联小程序）原样留着，等这个人完成关联时由
--    MiniLinkService → SysClientUserAuthService.adoptMiniOpenidRows 改挂。
--
-- 上线顺序：新代码按 user_id 查授权，旧代码按小程序 openid 查。
-- 部署新代码后马上执行本脚本，中间这段时间已关联用户在门户里看不到应用。
-- SysClientUserAuthMapper 开了 5 分钟二级缓存，脚本跑完最多 5 分钟后才会生效，
-- 要立即生效就重启服务。
--
-- 可重复执行：改挂后 user_id 是 18 位短码，不会再匹配到 mini_openid。

ALTER TABLE `wx_account`
  ADD COLUMN IF NOT EXISTS `scan_callback_hosts` varchar(512) DEFAULT NULL
    COMMENT '扫码回调域名白名单，逗号分隔的主机名，为空时拒绝所有回调'
    AFTER `mini_secret`;

ALTER TABLE `sys_client_user_auth`
  MODIFY COLUMN `user_id` varchar(50) NOT NULL
    COMMENT 'user_type=wx_user 时为 wx_user.user_id（服务号粉丝）';

-- 粉丝名下已有同一应用的行时不改挂，留给 adoptMiniOpenidRows 合并（它会删掉旧行）
UPDATE `sys_client_user_auth` a
  JOIN `wx_user` u
    ON u.`mini_openid` = a.`user_id`
  LEFT JOIN `sys_client_user_auth` b
    ON b.`user_type` = a.`user_type`
   AND b.`user_id` = u.`user_id`
   AND b.`client_code` = a.`client_code`
   SET a.`user_id` = u.`user_id`
 WHERE a.`user_type` = 'wx_user'
   AND b.`id` IS NULL;

-- 核对：remaining_mini_openid_rows 是还挂在小程序 openid 上的行（未关联小程序或撞了唯一键）
SELECT
  SUM(u.`user_id` IS NOT NULL) AS wx_user_id_rows,
  SUM(u.`user_id` IS NULL)     AS remaining_mini_openid_rows
FROM `sys_client_user_auth` a
LEFT JOIN `wx_user` u ON u.`user_id` = a.`user_id`
WHERE a.`user_type` = 'wx_user';
