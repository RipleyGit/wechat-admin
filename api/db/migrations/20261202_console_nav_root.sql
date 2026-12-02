-- 运营台导航独立根节点。
--
-- 背景：sys_menu 里还留着旧版前端的菜单行（wx/wx-menu、wx/article、
-- wx/wx-assets 等），它们同样是 type=1、url 以 wx/ 开头，和 20261201 种的新导航
-- 混在一起。按 url 前缀过滤会把旧菜单也带进新前端（这些页面没有对应路由）。
--
-- 做法：建一个独立根节点「运营台导航」，把 11 个新导航行挂到它下面，
-- 接口只返回该根节点的子菜单。旧菜单保持原样，不影响旧接口的权限。
--
-- 可重复执行：根节点按名称判重；reparent 按 url 列表更新，多次执行结果一致。

INSERT INTO `sys_menu` (`parent_id`, `name`, `url`, `perms`, `type`, `icon`, `order_num`)
SELECT 0, '运营台导航', NULL, NULL, 0, 'Grid', 0
FROM DUAL
WHERE NOT EXISTS (
  SELECT 1 FROM `sys_menu` WHERE `name` = '运营台导航' AND `parent_id` = 0 AND `type` = 0
);

-- MySQL 不能在 UPDATE 的子查询里直接引用目标表，套一层派生表让优化器物化。
UPDATE `sys_menu`
SET `parent_id` = (
  SELECT `menu_id` FROM (
    SELECT `menu_id` FROM `sys_menu`
    WHERE `name` = '运营台导航' AND `parent_id` = 0 AND `type` = 0
    LIMIT 1
  ) t
)
WHERE `url` IN (
  'wx/',
  'wx/followers',
  'wx/tags',
  'wx/materials',
  'wx/menu',
  'wx/messages',
  'wx/replies',
  'wx/qrcodes',
  'wx/notify',
  'wx/clientuserauth',
  'wx/mqtt'
);
