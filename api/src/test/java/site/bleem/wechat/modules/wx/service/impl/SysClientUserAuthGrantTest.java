package site.bleem.wechat.modules.wx.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import site.bleem.wechat.modules.wx.entity.SysClientUserAuth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 扫码绑定回调开通应用：grantAsDefault 只对新建的行生效。
 */
class SysClientUserAuthGrantTest {

    private static final String USER_ID = "3f9a1c0e7b2d4a6c8e";

    private SysClientUserAuthServiceImpl spyWith(SysClientUserAuth existing) {
        SysClientUserAuthServiceImpl service = Mockito.spy(new SysClientUserAuthServiceImpl());
        doReturn(existing).when(service).getOne(ArgumentMatchers.<Wrapper<SysClientUserAuth>>any(), eq(false));
        doReturn(true).when(service).save(any(SysClientUserAuth.class));
        doReturn(true).when(service).update(ArgumentMatchers.<Wrapper<SysClientUserAuth>>any());
        return service;
    }

    @Test
    void newRowAsDefaultClearsOthersFirst() {
        SysClientUserAuthServiceImpl service = spyWith(null);

        service.grant(USER_ID, "app_pco", true);

        ArgumentCaptor<SysClientUserAuth> saved = ArgumentCaptor.forClass(SysClientUserAuth.class);
        org.mockito.InOrder order = inOrder(service);
        order.verify(service).update(ArgumentMatchers.<Wrapper<SysClientUserAuth>>any());
        order.verify(service).save(saved.capture());
        assertEquals("app_pco", saved.getValue().getClientCode());
        assertEquals(true, saved.getValue().getIsDefault());
        assertEquals(1, saved.getValue().getStatus());
    }

    @Test
    void newRowWithoutDefaultLeavesOthers() {
        SysClientUserAuthServiceImpl service = spyWith(null);

        service.grant(USER_ID, "app_pco", false);

        ArgumentCaptor<SysClientUserAuth> saved = ArgumentCaptor.forClass(SysClientUserAuth.class);
        verify(service).save(saved.capture());
        assertEquals(false, saved.getValue().getIsDefault());
        verify(service, never()).update(ArgumentMatchers.<Wrapper<SysClientUserAuth>>any());
    }

    @Test
    void existingEnabledRowUntouchedEvenAsDefault() {
        SysClientUserAuth row = new SysClientUserAuth(USER_ID, "app_pco");
        row.setId(7L);
        SysClientUserAuthServiceImpl service = spyWith(row);

        service.grant(USER_ID, "app_pco", true);

        verify(service, never()).save(any(SysClientUserAuth.class));
        verify(service, never()).update(ArgumentMatchers.<Wrapper<SysClientUserAuth>>any());
    }

    @Test
    void existingDisabledRowReEnabledButDefaultUnchanged() {
        SysClientUserAuth row = new SysClientUserAuth(USER_ID, "app_pco");
        row.setId(7L);
        row.setStatus(0);
        SysClientUserAuthServiceImpl service = spyWith(row);

        service.grant(USER_ID, "app_pco", true);

        ArgumentCaptor<Wrapper<SysClientUserAuth>> update = ArgumentCaptor.forClass(Wrapper.class);
        verify(service).update(update.capture());
        String sql = update.getValue().getSqlSet();
        assertTrue(sql.contains("status") && !sql.contains("is_default"), sql);
        verify(service, never()).save(any(SysClientUserAuth.class));
    }
}
