-- 自动回复规则增加「触发类型」，支持窗口重开欢迎语与会话收尾提醒
--
-- keyword（默认）：现有的关键词 / 关注 / 扫码 / 菜单事件回复
-- window_open   ：粉丝发来消息、且距上次真实互动超过 48 小时（窗口重开）时发送
-- window_closing：会话收尾提醒。本轮已发满 threshold_count-1 条，或窗口剩余不足
--                 remind_before_hours 小时，两者任一满足即发送
--
-- 存量规则一律回填为 keyword（列默认值），行为不变。
-- 可重复执行。

ALTER TABLE `wx_msg_reply_rule`
  ADD COLUMN IF NOT EXISTS `trigger_type` varchar(16) NOT NULL DEFAULT 'keyword'
    COMMENT '触发类型：keyword 关键词/事件，window_open 窗口重开欢迎语，window_closing 会话收尾提醒',
  ADD COLUMN IF NOT EXISTS `threshold_count` int(11) NOT NULL DEFAULT 4
    COMMENT '收尾提醒：本轮已发满该值减 1 条客服消息即提醒（微信每轮上限 5 条，取值 1~4）',
  ADD COLUMN IF NOT EXISTS `remind_before_hours` int(11) NOT NULL DEFAULT 6
    COMMENT '收尾提醒：窗口剩余不足该小时数即提醒',
  ADD COLUMN IF NOT EXISTS `recheck_minutes` int(11) NOT NULL DEFAULT 10
    COMMENT '收尾提醒：未命中条件时，每隔该分钟数重新检查一次';
