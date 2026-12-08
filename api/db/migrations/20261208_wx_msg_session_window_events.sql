-- 修正 48h 客服消息窗口：只按真正的用户互动重算 last_in_time
--
-- 背景：wx_msg_session.last_in_time 以前对所有入站消息（含事件）一律刷新。微信的
-- 48h 窗口只认用户发消息 / 关注 / 扫码 / 点菜单，LOCATION（用户上报地理位置）和
-- 模板下发结果、客服会话状态等事件不算。结果这类事件把窗口无限续期，后台私信页
-- 显示"可回复、还剩 N 小时"，真正发送时微信返回 45015。
--
-- 代码侧同一天在 WxMsgSessionServiceImpl.resetsWindow() 修掉了；
-- 这里把历史数据按同一口径重算。可重复执行（每次都是按 wx_msg 重新求最大值）。

UPDATE `wx_msg_session` s
SET s.`last_in_time` = (
    SELECT MAX(m.`create_time`)
    FROM `wx_msg` m
    WHERE m.`appid` = s.`appid`
      AND m.`openid` = s.`openid`
      AND m.`in_out` = 0
      AND (
        m.`msg_type` <> 'event'
        OR LOWER(JSON_UNQUOTE(JSON_EXTRACT(m.`detail`, '$.event'))) IN (
            'subscribe', 'scan', 'click', 'view',
            'scancode_push', 'scancode_waitmsg',
            'pic_sysphoto', 'pic_photo_or_album', 'pic_weixin',
            'location_select', 'user_enter_tempsession'
        )
      )
);
