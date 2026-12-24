package site.bleem.wechat.modules.wx.service.impl;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import site.bleem.wechat.modules.wx.config.MinioProperties;
import site.bleem.wechat.modules.wx.config.WxHttpProxyProperties;
import site.bleem.wechat.modules.wx.entity.SysClientUserAuth;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.service.ClientTokenSigner;
import site.bleem.wechat.modules.wx.service.MediaStoreService;
import site.bleem.wechat.modules.wx.service.MiniLinkTokenCodec;
import site.bleem.wechat.modules.wx.service.SysClientUserAuthService;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.modules.wx.service.WxUserService;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

/**
 * 验收：未关联小程序的粉丝被扫码回调开通 app_pco，之后完成小程序关联，
 * /wxMiniUser/login 的 appCodes 含 app_pco。
 *
 * 授权表用内存列表模拟（按 user_id 存取，和 SysClientUserAuthServiceImpl 的键一致），
 * jscode2session 打桩成固定小程序 openid。
 */
class WxMiniAuthServiceImplTest {

    private static final String MINI_APPID = "wx62c3973df7065a2b";
    private static final String MINI_OPENID = "o-mini-openid";
    private static final String USER_ID = "3f9a1c0e7b2d4a6c8e";

    @Test
    void unlinkedFanGrantedThenLinkedSeesApp() {
        List<SysClientUserAuth> table = new CopyOnWriteArrayList<>();
        SysClientUserAuthService authService = Mockito.mock(SysClientUserAuthService.class);
        doAnswer(inv -> table.add(new SysClientUserAuth(inv.getArgument(0), inv.getArgument(1))))
            .when(authService).grant(anyString(), anyString());
        when(authService.listEnabled(anyString())).thenAnswer(inv -> table.stream()
            .filter(r -> r.getUserId().equals(inv.getArgument(0)) && r.getStatus() == 1)
            .collect(Collectors.toList()));

        // wx_user 里这个粉丝：一开始没关联小程序
        WxUser fan = new WxUser("o-service-openid");
        fan.setUserId(USER_ID);
        AtomicReference<WxUser> linked = new AtomicReference<>();
        WxUserService wxUserService = Mockito.mock(WxUserService.class);
        when(wxUserService.getOne(any(), eq(false))).thenAnswer(inv -> linked.get());

        WxMiniAuthServiceImpl service = Mockito.spy(new WxMiniAuthServiceImpl(
            wxUserService, Mockito.mock(WxAccountService.class), authService,
            Mockito.mock(ClientTokenSigner.class), Mockito.mock(MediaStoreService.class),
            new MinioProperties(), new WxHttpProxyProperties(), new MiniLinkTokenCodec("")));
        doReturn(MINI_OPENID).when(service).code2Openid(eq(MINI_APPID), anyString());

        // 1. 扫码回调开通：这时还没有小程序 openid，只有粉丝 user_id
        authService.grant(USER_ID, "app_pco");

        Map<String, Object> before = service.login(MINI_APPID, "code-1", null);
        assertEquals(false, before.get("serviceLinked"));

        // 2. 完成小程序关联：wx_user 这一行写上 mini_openid（MiniLinkService.link）
        fan.setMiniAppid(MINI_APPID);
        fan.setMiniOpenid(MINI_OPENID);
        linked.set(fan);

        Map<String, Object> after = service.login(MINI_APPID, "code-2", null);
        assertEquals(true, after.get("serviceLinked"));
        assertEquals(USER_ID, after.get("userId"));
        @SuppressWarnings("unchecked")
        List<String> appCodes = (List<String>) after.get("appCodes");
        assertTrue(appCodes.contains("app_pco"), "appCodes 应含 app_pco，实际 " + appCodes);
    }
}
