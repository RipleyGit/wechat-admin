package site.bleem.wechat.modules.wx.controller;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.modules.wx.service.WxUserService;

/**
 * 公众号 H5 页面（/wxAuth、/wxUser、/wxUserTags，均为 anon）的身份 cookie 解析。
 *
 * 公众号：cookie accountId，过渡期兼容旧 cookie appid。
 * 粉丝：cookie userId（网页授权后由 /wxAuth 写入），过渡期兼容旧 cookie openid。
 *
 * 注意：这两个 cookie 都没有签名，和原来的 openid cookie 一样可被伪造
 * （openidToken 从来没被校验过）。这里只是换标识，没有加强鉴权。
 */
@Component
public class H5Identity {
    public static final String USER_ID_COOKIE = "userId";
    public static final String ACCOUNT_ID_COOKIE = "accountId";

    private final WxAccountService wxAccountService;
    private final WxUserService wxUserService;

    public H5Identity(WxAccountService wxAccountService, WxUserService wxUserService) {
        this.wxAccountService = wxAccountService;
        this.wxUserService = wxUserService;
    }

    /** cookie 里的公众号换成 appid（调微信接口用），解析不到返回 null */
    public String appid(String accountIdCookie, String legacyAppidCookie) {
        if (StringUtils.hasText(accountIdCookie)) {
            return wxAccountService.appidOf(accountIdCookie);
        }
        return wxAccountService.accountIdOf(legacyAppidCookie) == null ? null : legacyAppidCookie;
    }

    /** cookie 里的粉丝，限定在该公众号下；解析不到返回 null */
    public WxUser fan(String appid, String userIdCookie, String legacyOpenidCookie) {
        WxUser fan;
        if (StringUtils.hasText(userIdCookie)) {
            fan = wxUserService.getByUserId(userIdCookie);
        } else {
            fan = wxUserService.getByOpenid(legacyOpenidCookie);
            if (fan == null && StringUtils.hasText(legacyOpenidCookie) && appid != null) {
                // 本地还没同步到这个粉丝：和原来一样先从微信拉一次资料
                wxUserService.refreshUserInfo(legacyOpenidCookie, appid);
                fan = wxUserService.getByOpenid(legacyOpenidCookie);
            }
        }
        // 按 account_id 校验归属，不再读 fan.appid 列
        if (fan == null || appid == null) {
            return null;
        }
        String fanAccountId = fan.getAccountId();
        if (fanAccountId == null || !fanAccountId.equals(wxAccountService.accountIdOf(appid))) {
            return null;
        }
        return fan;
    }
}
