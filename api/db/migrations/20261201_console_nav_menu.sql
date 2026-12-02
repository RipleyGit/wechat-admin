-- 运营台左侧导航改为从 sys_menu 读取（GET /manage/console/nav）。
--
-- 之前导航写死在 web/src/layouts/ConsoleLayout.vue 的 const nav 里。这里把
-- 11 个页面菜单补齐到 sys_menu：url 用 wx/ 前缀（和已有的 wx/mqtt、
-- wx/clientuserauth 一致），icon 存 Element Plus 图标组件名（前端映射表直接取，
-- 旧框架的小写图标名这里不再使用）。
--
-- 注意：
-- 1. 这些行是「菜单」（type=1），不是权限按钮（type=2）；接口权限码仍在各自的
--    migration 里种。没有 @RequiresPermissions 的接口不需要种按钮行。
-- 2. 可重复执行：按 url 判重；menu_id 不写死，父菜单按名称查。
-- 3. clientuserauth / mqtt 两行由历史 migration 种过，这里只更新图标和排序，
--    让 11 项按导航顺序排列。

-- 运营概览用 wx/（结尾斜杠），前端映射规则是去掉 wx/ 前缀，得到路由 /。
INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT p.`menu_id`, '运营概览', 'wx/', NULL, 1, 'Grid', 1
FROM (SELECT `menu_id` FROM `sys_menu` WHERE `name` = '微信管理' AND `parent_id` = 0 AND `type` = 0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `url` = 'wx/');

INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT p.`menu_id`, '微信用户', 'wx/followers', NULL, 1, 'UserFilled', 2
FROM (SELECT `menu_id` FROM `sys_menu` WHERE `name` = '微信管理' AND `parent_id` = 0 AND `type` = 0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `url` = 'wx/followers');

INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT p.`menu_id`, '用户标签', 'wx/tags', NULL, 1, 'PriceTag', 3
FROM (SELECT `menu_id` FROM `sys_menu` WHERE `name` = '微信管理' AND `parent_id` = 0 AND `type` = 0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `url` = 'wx/tags');

INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT p.`menu_id`, '素材中心', 'wx/materials', NULL, 1, 'Picture', 4
FROM (SELECT `menu_id` FROM `sys_menu` WHERE `name` = '微信管理' AND `parent_id` = 0 AND `type` = 0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `url` = 'wx/materials');

INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT p.`menu_id`, '自定义菜单', 'wx/menu', NULL, 1, 'Promotion', 5
FROM (SELECT `menu_id` FROM `sys_menu` WHERE `name` = '微信管理' AND `parent_id` = 0 AND `type` = 0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `url` = 'wx/menu');

INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT p.`menu_id`, '粉丝私信', 'wx/messages', NULL, 1, 'ChatLineRound', 6
FROM (SELECT `menu_id` FROM `sys_menu` WHERE `name` = '微信管理' AND `parent_id` = 0 AND `type` = 0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `url` = 'wx/messages');

INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT p.`menu_id`, '自动回复', 'wx/replies', NULL, 1, 'ChatDotRound', 7
FROM (SELECT `menu_id` FROM `sys_menu` WHERE `name` = '微信管理' AND `parent_id` = 0 AND `type` = 0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `url` = 'wx/replies');

INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT p.`menu_id`, '渠道二维码', 'wx/qrcodes', NULL, 1, 'Tickets', 8
FROM (SELECT `menu_id` FROM `sys_menu` WHERE `name` = '微信管理' AND `parent_id` = 0 AND `type` = 0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `url` = 'wx/qrcodes');

INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT p.`menu_id`, '事件消息', 'wx/notify', NULL, 1, 'BellFilled', 9
FROM (SELECT `menu_id` FROM `sys_menu` WHERE `name` = '微信管理' AND `parent_id` = 0 AND `type` = 0 LIMIT 1) p
WHERE NOT EXISTS (SELECT 1 FROM `sys_menu` WHERE `url` = 'wx/notify');

-- 已存在的两行：统一图标命名并排到 10、11 位（原先是 8、9，会和上面冲突）
UPDATE `sys_menu` SET `icon` = 'Cellphone', `order_num` = 10 WHERE `url` = 'wx/clientuserauth';
UPDATE `sys_menu` SET `icon` = 'Connection', `order_num` = 11 WHERE `url` = 'wx/mqtt';
