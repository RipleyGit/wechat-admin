package site.bleem.wechat.modules.wx.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.dao.DuplicateKeyException;
import site.bleem.wechat.modules.wx.config.MinioProperties;
import site.bleem.wechat.modules.wx.config.WxHttpProxyProperties;
import site.bleem.wechat.modules.wx.entity.SysClientUserAuth;
import site.bleem.wechat.modules.wx.entity.WxAccount;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.service.ClientTokenSigner;
import site.bleem.wechat.modules.wx.service.MediaStoreService;
import site.bleem.wechat.modules.wx.service.MiniLinkTokenCodec;
import site.bleem.wechat.modules.wx.service.SysClientUserAuthService;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.modules.wx.service.WxUserService;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录时按 linkToken 补关联：服务号消息把 user_id（签名过）带进门户，登录把小程序 openid
 * 写进那一行。未关联的粉丝点消息进门户，就能看到扫码时开通的 app_pco。
 */
class WxMiniAuthServiceLinkTokenTest {

    private static final String MINI_APPID = "wx62c3973df7065a2b";
    private static final String MINI_OPENID = "o-mini-openid";
    private static final String USER_ID = "3f9a1c0e7b2d4a6c8e";
    private static final String ACCOUNT_ID = "acc-1";
    private static final String SECRET = "0123456789abcdef0123456789abcdef-test";

    private WxUserService wxUserService;
    private SysClientUserAuthService authService;
    private MiniLinkTokenCodec codec;
    private WxMiniAuthServiceImpl service;
    private WxUser fan;

    @BeforeEach
    void setUp() {
        fan = new WxUser("o-service-openid");
        fan.setUserId(USER_ID);
        fan.setAccountId(ACCOUNT_ID);

        wxUserService = Mockito.mock(WxUserService.class);
        when(wxUserService.getById(USER_ID)).thenReturn(fan);
        // 这个小程序 openid 还没关联任何粉丝
        when(wxUserService.getOne(ArgumentMatchers.<Wrapper<WxUser>>any(), eq(false))).thenReturn(null);
        when(wxUserService.update(ArgumentMatchers.<Wrapper<WxUser>>any())).thenReturn(true);

        WxAccount account = new WxAccount();
        account.setAccountId(ACCOUNT_ID);
        WxAccountService wxAccountService = Mockito.mock(WxAccountService.class);
        when(wxAccountService.getByMiniAppid(MINI_APPID)).thenReturn(account);

        authService = Mockito.mock(SysClientUserAuthService.class);
        SysClientUserAuth pco = new SysClientUserAuth(USER_ID, "app_pco");
        List<SysClientUserAuth> rows = Collections.singletonList(pco);
        when(authService.listEnabled(USER_ID)).thenReturn(rows);

        codec = new MiniLinkTokenCodec(SECRET);
        service = Mockito.spy(new WxMiniAuthServiceImpl(
            wxUserService, wxAccountService, authService,
            Mockito.mock(ClientTokenSigner.class), Mockito.mock(MediaStoreService.class),
            new MinioProperties(), new WxHttpProxyProperties(), codec));
        doReturn(MINI_OPENID).when(service).code2Openid(eq(MINI_APPID), anyString());
    }

    @Test
    void validTokenLinksAndSeesGrantedApp() {
        Map<String, Object> view = service.login(MINI_APPID, "code", null, codec.issue(USER_ID));

        assertEquals(true, view.get("serviceLinked"));
        assertEquals(USER_ID, view.get("userId"));
        assertEquals(Collections.singletonList("app_pco"), view.get("appCodes"));
        verify(wxUserService).update(ArgumentMatchers.<Wrapper<WxUser>>any());
        verify(authService).adoptMiniOpenidRows(MINI_OPENID, USER_ID);
    }

    @Test
    void forgedOrPlainUserIdIgnored() {
        String forged = new MiniLinkTokenCodec("another-secret-another-secret-0000").issue(USER_ID);
        for (String bad : new String[]{forged, USER_ID, "garbage", ""}) {
            Map<String, Object> view = service.login(MINI_APPID, "code", null, bad);
            assertEquals(false, view.get("serviceLinked"), "应忽略: " + bad);
        }
        verify(wxUserService, never()).update(ArgumentMatchers.<Wrapper<WxUser>>any());
    }

    @Test
    void fanAlreadyLinkedToAnotherMiniOpenidRefused() {
        fan.setMiniAppid(MINI_APPID);
        fan.setMiniOpenid("o-someone-else");

        Map<String, Object> view = service.login(MINI_APPID, "code", null, codec.issue(USER_ID));

        assertEquals(false, view.get("serviceLinked"));
        verify(wxUserService, never()).update(ArgumentMatchers.<Wrapper<WxUser>>any());
    }

    @Test
    void fanOfAnotherAccountRefused() {
        fan.setAccountId("acc-other");

        Map<String, Object> view = service.login(MINI_APPID, "code", null, codec.issue(USER_ID));

        assertEquals(false, view.get("serviceLinked"));
        verify(wxUserService, never()).update(ArgumentMatchers.<Wrapper<WxUser>>any());
    }

    @Test
    void miniOpenidTakenByAnotherRowRefused() {
        when(wxUserService.update(ArgumentMatchers.<Wrapper<WxUser>>any()))
            .thenThrow(new DuplicateKeyException("uk_mini_openid"));

        Map<String, Object> view = service.login(MINI_APPID, "code", null, codec.issue(USER_ID));

        assertEquals(false, view.get("serviceLinked"));
        verify(authService, never()).adoptMiniOpenidRows(anyString(), anyString());
    }
}
