package site.bleem.wechat.modules.wx.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiniLinkTokenCodecTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef-test";
    private static final String USER_ID = "3f9a1c0e7b2d4a6c8e";
    private static final long NOW = 1_767_225_600L;

    private final MiniLinkTokenCodec codec = new MiniLinkTokenCodec(SECRET);

    @Test
    void roundTripAndFormat() {
        String token = codec.issue(USER_ID, NOW);
        assertEquals(USER_ID, codec.verify(token, NOW));
        // 门户 pages/clientEntry 的格式检查：[A-Za-z0-9._~-]{1,256}
        assertTrue(token.matches("[A-Za-z0-9._~-]{1,256}"), token);
        assertTrue(token.startsWith(USER_ID + "." + (NOW + MiniLinkTokenCodec.TTL_SECONDS) + "."), token);
    }

    @Test
    void expiredRejected() {
        String token = codec.issue(USER_ID, NOW);
        long exp = NOW + MiniLinkTokenCodec.TTL_SECONDS;
        assertEquals(USER_ID, codec.verify(token, exp));
        assertNull(codec.verify(token, exp + 1));
    }

    @Test
    void tamperedRejected() {
        String token = codec.issue(USER_ID, NOW);
        String[] parts = token.split("\\.");
        // 换 user_id、延长 exp、改签名，都不认
        assertNull(codec.verify("aaaaaaaaaaaaaaaaaa." + parts[1] + "." + parts[2], NOW));
        assertNull(codec.verify(parts[0] + "." + (Long.parseLong(parts[1]) + 1) + "." + parts[2], NOW));
        char last = parts[2].charAt(parts[2].length() - 1);
        String sig = parts[2].substring(0, parts[2].length() - 1) + (last == 'A' ? 'B' : 'A');
        assertNull(codec.verify(parts[0] + "." + parts[1] + "." + sig, NOW));
        // 明文 user_id、别的密钥签的
        assertNull(codec.verify(USER_ID, NOW));
        assertNull(codec.verify(new MiniLinkTokenCodec("another-secret-another-secret-0000").issue(USER_ID, NOW), NOW));
        assertNull(codec.verify("", NOW));
        assertNull(codec.verify(null, NOW));
    }

    @Test
    void disabledWithoutOrWithShortSecret() {
        for (String secret : new String[]{"", null, "too-short"}) {
            MiniLinkTokenCodec off = new MiniLinkTokenCodec(secret);
            assertFalse(off.isEnabled());
            assertNull(off.issue(USER_ID, NOW));
            assertNull(off.verify(codec.issue(USER_ID, NOW), NOW));
        }
    }

    @Test
    void badUserIdNotIssued() {
        assertNull(codec.issue(null, NOW));
        assertNull(codec.issue("", NOW));
        assertNull(codec.issue("has.dot", NOW));
    }
}
