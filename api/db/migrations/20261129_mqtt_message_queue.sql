-- MQTT 消息队列：订阅 + 转发规则
--
-- 方案见 .docs/mqtt-message-queue.md。订阅数据落库，重启后由
-- MqttConnectionService 恢复订阅；转发规则与订阅 1:1，删订阅级联删。
-- 可重复执行。

-- ── 订阅配置 ──────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS `mqtt_subscription` (
  `id`              bigint(20)   NOT NULL AUTO_INCREMENT,
  `appid`           varchar(64)  NOT NULL COMMENT '公众号 appid，创建时默认带入，发客服消息用这个号',
  `topic`           varchar(255) NOT NULL COMMENT '订阅主题，支持通配符 + / #',
  `qos`             tinyint(4)   NOT NULL DEFAULT 0 COMMENT 'QoS 0/1/2',
  `alias`           varchar(100) DEFAULT NULL COMMENT '别名，仅展示用',
  `subscription_id` varchar(100) DEFAULT NULL COMMENT '订阅标识符（MQTT 5 特性，v3 协议不生效，仅存储展示）',
  `user_properties` json         DEFAULT NULL COMMENT '用户属性 [{\"key\":..,\"value\":..}]，仅存储展示',
  `filter_keyword`  varchar(255) DEFAULT NULL COMMENT '预留：关键字过滤，NULL 不过滤，收到就转发',
  `enabled`         tinyint(1)   NOT NULL DEFAULT 1 COMMENT '0 停用（不订阅该 topic） 1 启用',
  `create_time`     datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`     datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_appid` (`appid`) USING BTREE,
  KEY `idx_topic` (`topic`(191)) USING BTREE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MQTT 订阅配置';

-- ── 转发规则（与订阅 1:1）────────────────────────────────
CREATE TABLE IF NOT EXISTS `mqtt_forward_rule` (
  `id`              bigint(20)   NOT NULL AUTO_INCREMENT,
  `subscription_id`  bigint(20)   NOT NULL COMMENT '关联 mqtt_subscription.id',
  `msg_type`        varchar(32)  NOT NULL DEFAULT 'text' COMMENT '消息类型，当前只有 text（微信文本客服消息），预留扩展',
  `target_openids`  json         NOT NULL COMMENT '目标粉丝 openid 数组 ["oXXX",...]',
  `enabled`         tinyint(1)   NOT NULL DEFAULT 1 COMMENT '0 停用 1 启用',
  `create_time`     datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`     datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uk_subscription_id` (`subscription_id`) USING BTREE,
  CONSTRAINT `fk_mqtt_forward_subscription`
    FOREIGN KEY (`subscription_id`) REFERENCES `mqtt_subscription` (`id`)
    ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MQTT 消息转发规则';

-- ── 菜单与权限 ────────────────────────────────────────────
INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT 6, 'MQTT 消息队列', 'wx/mqtt', NULL, 1, 'connection', 9
FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `url` = 'wx/mqtt');

INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT p.`menu_id`, b.`name`, NULL, b.`perms`, 2, NULL, 9
FROM (SELECT `menu_id` FROM `sys_menu` WHERE `url` = 'wx/mqtt' LIMIT 1) p
JOIN (
  SELECT '查看'   AS `name`, 'wx:mqtt:list'    AS `perms`
  UNION ALL SELECT '新增', 'wx:mqtt:save'
  UNION ALL SELECT '修改', 'wx:mqtt:update'
  UNION ALL SELECT '删除', 'wx:mqtt:delete'
  UNION ALL SELECT '发布', 'wx:mqtt:publish'
) b
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` m WHERE m.`perms` = b.`perms`);
