package site.bleem.wechat.config;

import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import site.bleem.wechat.common.annotation.CurrentAppid;
import site.bleem.wechat.common.exception.RRException;
import site.bleem.wechat.modules.wx.entity.WxAccount;
import site.bleem.wechat.modules.wx.service.WxAccountService;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;

/**
 * 运营台「当前公众号」的解析：cookie accountId → wx_account.appid。
 *
 * 前端选择公众号后只写 accountId cookie，appid 不再出现在浏览器里。
 * 过渡期兼容旧 cookie appid：上线前打开的页面 sessionStorage 里没有 accountId，
 * 不重新选公众号也能继续用。旧 cookie 在前端下次选择公众号时被清掉。
 *
 * 结果缓存在 request attribute，拦截器和参数解析共用一次查库。
 */
@Component
public class CurrentAccountResolver implements HandlerMethodArgumentResolver {

    public static final String ACCOUNT_ID_COOKIE = "accountId";
    /** 旧 cookie，过渡期兼容 */
    public static final String LEGACY_APPID_COOKIE = "appid";
    private static final String ATTR = CurrentAccountResolver.class.getName() + ".appid";

    private final WxAccountService wxAccountService;

    public CurrentAccountResolver(WxAccountService wxAccountService) {
        this.wxAccountService = wxAccountService;
    }

    /** 解析不到返回 null（没选公众号，或 accountId 已失效） */
    public String resolveAppid(HttpServletRequest request) {
        Object cached = request.getAttribute(ATTR);
        if (cached != null) {
            return cached.toString().isEmpty() ? null : cached.toString();
        }
        String appid = null;
        String accountId = cookie(request, ACCOUNT_ID_COOKIE);
        if (StringUtils.hasText(accountId)) {
            WxAccount account = wxAccountService.getByAccountId(accountId);
            appid = account == null ? null : account.getAppid();
        } else {
            String legacy = cookie(request, LEGACY_APPID_COOKIE);
            appid = StringUtils.hasText(legacy) ? legacy : null;
        }
        request.setAttribute(ATTR, appid == null ? "" : appid);
        return appid;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(CurrentAppid.class)
            && String.class.equals(parameter.getParameterType());
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                  NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        String appid = request == null ? null : resolveAppid(request);
        CurrentAppid ann = parameter.getParameterAnnotation(CurrentAppid.class);
        if (appid == null && ann != null && ann.required()) {
            throw new RRException("请先选择公众号");
        }
        return appid;
    }

    private static String cookie(HttpServletRequest request, String name) {
        if (request.getCookies() == null) {
            return null;
        }
        for (Cookie c : request.getCookies()) {
            if (name.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }
}
