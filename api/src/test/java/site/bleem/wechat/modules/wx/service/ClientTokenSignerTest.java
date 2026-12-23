package site.bleem.wechat.modules.wx.service;

import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验收：授权码 sub 是 18 位 wx_user.user_id，带 mini_openid，其余声明不变
 * （pco-mgr/docs/商户微信绑定方案.md 4.3）。
 */
class ClientTokenSignerTest {

    @Test
    void subIsUserIdAndCarriesMiniOpenid() throws Exception {
        ECKey key = new ECKeyGenerator(Curve.P_256).keyID("test-kid").generate();
        ClientTokenSigner signer = new ClientTokenSigner();
        ReflectionTestUtils.setField(signer, "privateJwkJson", key.toJSONString());
        signer.init();

        Map<String, Object> issued = signer.issue("app_pco", "3f9a1c0e7b2d4a6c8e", "o-mini-openid",
            "wx62c3973df7065a2b", Collections.singletonMap("nickname", "张三"));

        SignedJWT jwt = SignedJWT.parse((String) issued.get("token"));
        assertTrue(jwt.verify(new ECDSAVerifier(key.toPublicJWK())));
        JWTClaimsSet claims = jwt.getJWTClaimsSet();
        assertEquals("3f9a1c0e7b2d4a6c8e", claims.getSubject());
        assertEquals(18, claims.getSubject().length());
        assertEquals("o-mini-openid", claims.getStringClaim("mini_openid"));
        assertEquals("wx62c3973df7065a2b", claims.getStringClaim("mini_appid"));
        assertEquals(ClientTokenSigner.ISSUER, claims.getIssuer());
        assertEquals(Collections.singletonList("app_pco"), claims.getAudience());
        assertEquals("张三", claims.getStringClaim("nickname"));
        assertTrue(claims.getJWTID() != null && claims.getIssueTime() != null && claims.getExpirationTime() != null);
        assertEquals("test-kid", jwt.getHeader().getKeyID());
    }
}
