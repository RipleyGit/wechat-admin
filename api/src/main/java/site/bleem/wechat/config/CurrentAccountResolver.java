package site.bleem.wechat.config;

import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import site.bleem.wechat.common.annotation.CurrentAccountId;
import site.bleem.wechat.common.annotation.CurrentAppid;
import site.bleem.wechat.common.exception.RRException;
import site.bleem.wechat.modules.wx.service.WxAccountService;

import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;

/**
 * 运营台「当前公众号」的解析：cookie accountId（wx_account 主键）。
 *
 * 前端选择公众号后只写 accountId cookie，appid 不再出现在浏览器里。
 * 过渡期兼容旧 cookie appid：换成 account_id 再用。
 *
 * 支持两种注入：{@link CurrentAccountId}（业务查询用）和 {@link CurrentAppid}（调微信接口用）。
 * 结果缓存在 request attribute，拦截器和参数解析共用一次查库。
 */
@Component
public class CurrentAccountResolver implements HandlerMethodArgumentResolver {

    public static final String ACCOUNT_ID_COOKIE = "accountId";
    /** 旧 cookie，过渡期兼容 */
    public static final String LEGACY_APPID_COOKIE = "appid";
    private static final String ATTR = CurrentAccountResolver.class.getName() + ".accountId";

    private final WxAccountService wxAccountService;

    public CurrentAccountResolver(WxAccountService wxAccountService) {
        this.wxAccountService = wxAccountService;
    }

    /** 解析不到返回 null（没选公众号，或 accountId 已失效） */
    public String resolveAccountId(HttpServletRequest request) {
        Object cached = request.getAttribute(ATTR);
        if (cached != null) {
            return cached.toString().isEmpty() ? null : cached.toString();
        }
        String accountId = null;
        String fromCookie = cookie(request, ACCOUNT_ID_COOKIE);
        if (StringUtils.hasText(fromCookie)) {
            // 校验存在：cookie 是客户端给的，不存在的 accountId 当没选
            accountId = wxAccountService.appidOf(fromCookie) == null ? null : fromCookie;
        } else {
            accountId = wxAccountService.accountIdOf(cookie(request, LEGACY_APPID_COOKIE));
        }
        request.setAttribute(ATTR, accountId == null ? "" : accountId);
        return accountId;
    }

    /** 当前公众号的 appid，调微信接口用；解析不到返回 null */
    public String resolveAppid(HttpServletRequest request) {
        String accountId = resolveAccountId(request);
        return accountId == null ? null : wxAccountService.appidOf(accountId);
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return (parameter.hasParameterAnnotation(CurrentAppid.class)
                || parameter.hasParameterAnnotation(CurrentAccountId.class))
            && String.class.equals(parameter.getParameterType());
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                  NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        CurrentAccountId accountAnn = parameter.getParameterAnnotation(CurrentAccountId.class);
        CurrentAppid appidAnn = parameter.getParameterAnnotation(CurrentAppid.class);
        String value = request == null ? null
            : accountAnn != null ? resolveAccountId(request) : resolveAppid(request);
        boolean required = accountAnn != null ? accountAnn.required() : appidAnn == null || appidAnn.required();
        if (value == null && required) {
            throw new RRException("请先选择公众号");
        }
        return value;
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
