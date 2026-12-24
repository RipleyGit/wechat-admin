package site.bleem.wechat.modules.wx.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 小程序关联凭据（linkToken）：服务号客服消息里带给门户的「这个人是哪个 wx_user」。
 *
 * 小程序和服务号没绑同一个开放平台，jscode2session 拿不到 unionid，光凭小程序 openid
 * 认不出对应的粉丝。门户的关联引导页（网页授权）已下线，改为由服务号消息把身份带进来：
 * wechat-admin 发消息时知道是哪个粉丝，在小程序跳转路径上追加 {@code linkToken}，门户
 * 登录时原样交回，{@link WxMiniAuthService#login} 验签后把小程序 openid 写进那一行。
 *
 * 格式 {@code <user_id>.<exp>.<sig>}，sig = base64url(HMAC-SHA256(密钥, "mini-link\n" + user_id + "\n" + exp))，
 * 无填充。必须签名：user_id 在授权码 sub、pco 的 merchant_wx_user、后台和日志里都看得到，
 * 只认明文 user_id 等于谁知道一个商户的 user_id 就能抢先把自己的微信绑上去。
 *
 * 字符集只有 base64url 和点号，和门户 pages/clientEntry 的格式检查一致，微信对页面 query
 * 解码一次前后不变。
 *
 * 密钥配在 wx.mini.link-token-secret（≥ 32 字符），不入仓库。不配则不签发、也不消费，
 * 登录照旧。
 */
@Slf4j
@Component
public class MiniLinkTokenCodec {

    /** 有效期 7 天：客服消息可能隔几天才点 */
    public static final long TTL_SECONDS = 7L * 24 * 3600;
    static final int MIN_SECRET_LENGTH = 32;

    private static final String DOMAIN = "mini-link";
    private static final Pattern FORMAT =
        Pattern.compile("^([A-Za-z0-9]{1,32})\\.([0-9]{1,12})\\.([A-Za-z0-9_-]{43})$");

    /** null 表示未配置 */
    private final byte[] key;

    public MiniLinkTokenCodec(@Value("${wx.mini.link-token-secret:}") String secret) {
        if (!StringUtils.hasText(secret)) {
            log.warn("[小程序关联凭据] 未配置 wx.mini.link-token-secret，服务号消息不带 linkToken，"
                + "未关联的用户点消息进门户会显示「暂未开通」");
            this.key = null;
        } else if (secret.length() < MIN_SECRET_LENGTH) {
            log.error("[小程序关联凭据] wx.mini.link-token-secret 少于 {} 个字符，视为未配置", MIN_SECRET_LENGTH);
            this.key = null;
        } else {
            this.key = secret.getBytes(StandardCharsets.UTF_8);
        }
    }

    public boolean isEnabled() {
        return key != null;
    }

    /** 签发。未配置密钥或 user_id 不合格返回 null，调用方照常发消息、不带 linkToken */
    public String issue(String userId) {
        return issue(userId, System.currentTimeMillis() / 1000);
    }

    String issue(String userId, long nowSeconds) {
        if (key == null || userId == null || !userId.matches("[A-Za-z0-9]{1,32}")) {
            return null;
        }
        long exp = nowSeconds + TTL_SECONDS;
        return userId + "." + exp + "." + sign(userId, exp);
    }

    /** 验签。通过返回 user_id；格式不对、签名不对、已过期、未配置密钥一律返回 null */
    public String verify(String token) {
        return verify(token, System.currentTimeMillis() / 1000);
    }

    String verify(String token, long nowSeconds) {
        if (key == null || token == null) {
            return null;
        }
        Matcher m = FORMAT.matcher(token);
        if (!m.matches()) {
            return null;
        }
        String userId = m.group(1);
        long exp;
        try {
            exp = Long.parseLong(m.group(2));
        } catch (NumberFormatException e) {
            return null;
        }
        byte[] expected = sign(userId, exp).getBytes(StandardCharsets.US_ASCII);
        byte[] actual = m.group(3).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, actual)) {
            return null;
        }
        return exp < nowSeconds ? null : userId;
    }

    private String sign(String userId, long exp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] digest = mac.doFinal((DOMAIN + "\n" + userId + "\n" + exp).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 签名失败", e);
        }
    }
}
