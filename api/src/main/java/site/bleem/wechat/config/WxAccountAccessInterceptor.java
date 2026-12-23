package site.bleem.wechat.config;

import org.apache.shiro.SecurityUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import site.bleem.wechat.modules.sys.entity.SysUserEntity;
import site.bleem.wechat.modules.wx.service.WxAccountAccessService;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * 校验当前登录用户能不能操作「当前公众号」。当前公众号由 cookie accountId 解析，
 * 见 {@link CurrentAccountResolver}。
 */
@Component
public class WxAccountAccessInterceptor implements HandlerInterceptor {
    private final WxAccountAccessService wxAccountAccessService;
    private final CurrentAccountResolver currentAccountResolver;

    public WxAccountAccessInterceptor(WxAccountAccessService wxAccountAccessService,
                                      CurrentAccountResolver currentAccountResolver) {
        this.wxAccountAccessService = wxAccountAccessService;
        this.currentAccountResolver = currentAccountResolver;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        SysUserEntity user = (SysUserEntity) SecurityUtils.getSubject().getPrincipal();
        if (user != null) {
            wxAccountAccessService.assertAccessible(user.getUserId(), currentAccountResolver.resolveAccountId(request));
        }
        return true;
    }
}
