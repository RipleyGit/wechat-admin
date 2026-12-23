package site.bleem.wechat.modules.wx.controller;

import site.bleem.wechat.common.annotation.CurrentAppid;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import site.bleem.wechat.common.utils.Constant;
import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.sys.controller.AbstractController;
import site.bleem.wechat.modules.sys.entity.SysMenuEntity;
import site.bleem.wechat.modules.sys.service.SysMenuService;
import site.bleem.wechat.modules.wx.entity.WxAccount;
import site.bleem.wechat.modules.wx.service.WxAccountAccessService;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.modules.wx.dto.WxAccountConfigView;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/manage/console")
public class WxConsoleController extends AbstractController {
    private final WxAccountAccessService wxAccountAccessService;
    private final SysMenuService sysMenuService;
    private final WxAccountService wxAccountService;

    public WxConsoleController(WxAccountAccessService wxAccountAccessService,
                               SysMenuService sysMenuService,
                               WxAccountService wxAccountService) {
        this.wxAccountAccessService = wxAccountAccessService;
        this.sysMenuService = sysMenuService;
        this.wxAccountService = wxAccountService;
    }

    /**
     * 运营台导航的根菜单名（migrations/20261202_console_nav_root.sql）。
     * 旧版前端遗留的 wx/* 菜单也挂在「微信管理」下，不能按 url 前缀过滤，
     * 否则会把 wx/article、wx/wx-menu 这些本前端没有路由的页面一起返回。
     */
    private static final String CONSOLE_NAV_ROOT = "运营台导航";

    /**
     * 运营台左侧导航。
     *
     * 菜单数据在 sys_menu：「运营台导航」根节点下的 type=1 行，icon 存 Element Plus
     * 组件名（种在 migrations/20261201_console_nav_menu.sql）。超管看全量，普通用户
     * 按角色菜单过滤（SysMenuService.queryUserAllMenu，与 /sys/menu/nav 同一数据源）。
     *
     * 不复用 /sys/menu/nav：那里返回老框架的树形菜单（系统管理、管理员列表等），
     * 本前端没有对应路由，还要附带一整包 permissions，前端得自己过滤拍平。
     */
    @GetMapping("/nav")
    public R nav() {
        SysMenuEntity root = sysMenuService.getOne(new QueryWrapper<SysMenuEntity>()
                .eq("name", CONSOLE_NAV_ROOT).eq("parent_id", 0).eq("type", 0)
                .last("LIMIT 1"));
        if (root == null) {
            return R.ok().put(Collections.emptyList());
        }
        Long userId = getUserId();
        List<SysMenuEntity> menus = userId == Constant.SUPER_ADMIN
                ? sysMenuService.list()
                : sysMenuService.queryUserAllMenu(userId);
        List<Map<String, Object>> items = menus.stream()
                .filter(m -> Integer.valueOf(1).equals(m.getType()))
                .filter(m -> root.getMenuId().equals(m.getParentId()))
                .sorted(Comparator.comparing(SysMenuEntity::getOrderNum,
                        Comparator.nullsLast(Integer::compareTo)))
                .map(m -> {
                    Map<String, Object> item = new HashMap<>(4);
                    item.put("name", m.getName());
                    item.put("url", m.getUrl());
                    item.put("icon", m.getIcon());
                    return item;
                })
                .collect(Collectors.toList());
        return R.ok().put(items);
    }

    @GetMapping("/accounts")
    public R accounts() {
        List<WxAccount> accounts = wxAccountAccessService.getAccessibleAccounts(getUserId());
        return R.ok().put(accounts.stream()
            .map(WxAccountConfigView::from)
            .collect(Collectors.toList()));
    }

    @GetMapping("/context")
    public R context(@CurrentAppid(required = false) String appid) {
        wxAccountAccessService.assertAccessible(getUserId(), appid);
        WxAccount account = wxAccountService.getByAppid(appid);
        java.util.Map<String, Object> data = new java.util.LinkedHashMap<>(2);
        data.put("accountId", account == null ? null : account.getAccountId());
        data.put("appid", appid);
        return R.ok().put(data);
    }
}
