package site.bleem.wechat.modules.wx.service;

import site.bleem.wechat.modules.wx.entity.WxAccount;

import java.util.List;

public interface WxAccountAccessService {
    List<WxAccount> getAccessibleAccounts(Long userId);

    /**
     * 校验运营能否操作该公众号（按 sys_user_wx_account.account_id）。超管放行
     */
    void assertAccessible(Long userId, String accountId);
}
