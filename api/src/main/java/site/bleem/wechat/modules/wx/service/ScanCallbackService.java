package site.bleem.wechat.modules.wx.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.parser.Feature;
import lombok.extern.slf4j.Slf4j;
import me.chanjar.weixin.common.api.WxConsts;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.mp.bean.kefu.WxMpKefuMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import site.bleem.wechat.modules.wx.entity.WxMsg;

import javax.annotation.PreDestroy;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 扫码绑定回调：带回调的扫码 token 被扫到时，签名 POST 给业务方（pco-mgr），按响应开通应用、给扫码人回消息。
 * 契约见 pco-mgr/docs/商户微信绑定方案.md 4.1、4.2。
 *
 * 签名：X-Signature = hex(HMAC_SHA256(公众号推送密钥, X-Timestamp + "\n" + X-Nonce + "\n" + 请求体原始字节))。
 * 请求体先序列化成字节，签名和发送用同一份。
 *
 * 响应处理：
 * <ul>
 *   <li>业务 code=200：有 grantClientCode 就开通该应用（grantAsDefault=true 且是新开通时设为默认应用），
 *   reply 非空发给扫码人</li>
 *   <li>业务 code=400：不开通，reply 非空发给扫码人</li>
 *   <li>业务 code=401 / 其他、HTTP 3xx/4xx：不重试，记错误日志</li>
 *   <li>超时（5 秒）/ 网络错误 / HTTP 5xx：按 1s、5s、30s 重试 3 次，全部失败给扫码人发失败提示</li>
 * </ul>
 * 微信回调线程有 5 秒预算，回调一律放到自己的线程池里跑，重试用定时调度，不占线程睡眠。
 */
@Slf4j
@Service
public class ScanCallbackService {

    /** token → 回调配置 JSON {event, callbackUrl, bizParams}，与二维码同寿 */
    public static final String CALLBACK_KEY = "wx:scan:callback:";

    public static final Pattern EVENT_PATTERN = Pattern.compile("^[a-z_]{1,32}$");
    public static final int MAX_BIZ_PARAMS_BYTES = 1024;
    public static final int MAX_CALLBACK_URL_LENGTH = 512;

    static final String FAILURE_REPLY = "❌ 绑定失败，请稍后重试或联系服务商";
    private static final long[] DEFAULT_RETRY_DELAYS_MS = {1000L, 5000L, 30000L};
    private static final int TIMEOUT_MS = 5000;
    /** 微信客服文本消息上限 */
    private static final int MAX_REPLY_BYTES = 2048;
    private static final int MAX_RESPONSE_BYTES = 64 * 1024;
    private static final Pattern HOST_PATTERN =
        Pattern.compile("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 回调结果落地的动作，抽出来是为了单测能替换 */
    interface Actions {
        void grant(String userId, String clientCode, boolean asDefault);

        void sendText(Callback cb, String content);

        /** 给扫码人签发小程序关联凭据，见 {@link MiniLinkTokenCodec}。null 表示不带 */
        default String linkToken(String userId) {
            return null;
        }
    }

    /** reply 里指向门户「换码后返回」入口的小程序路径，引号内的整段 */
    private static final Pattern PORTAL_ENTRY_PATH =
        Pattern.compile("(data-miniprogram-path=\")(/?pages/clientEntry/clientEntry\\?[^\"]*)(\")");

    /** 一次扫码对应的回调 */
    static class Callback {
        String appid;
        String openid;
        String userId;
        String url;
        String secret;
        byte[] body;
    }

    private final Actions actions;
    private final long[] retryDelaysMs;
    private final ScheduledExecutorService scheduler;

    @Autowired
    public ScanCallbackService(SysClientUserAuthService authService, WxMpService wxMpService,
                               WxMsgService wxMsgService, WxAccountService wxAccountService,
                               MiniLinkTokenCodec linkTokenCodec) {
        this(new Actions() {
            @Override
            public void grant(String userId, String clientCode, boolean asDefault) {
                authService.grant(userId, clientCode, asDefault);
            }

            @Override
            public String linkToken(String userId) {
                return linkTokenCodec.issue(userId);
            }

            @Override
            public void sendText(Callback cb, String content) {
                try {
                    wxMpService.switchoverTo(cb.appid);
                    wxMpService.getKefuService().sendKefuMessage(
                        WxMpKefuMessage.TEXT().toUser(cb.openid).content(content).build());
                } catch (Exception e) {
                    log.warn("[扫码回调] 客服消息发送失败 appid={} userId={}", cb.appid, cb.userId, e);
                    return;
                }
                // 客服消息占每轮 5 条额度，会话收尾提醒按 wx_msg 计数，发出去的要记下来
                try {
                    WxMsg msg = WxMsg.buildOutMsg(WxConsts.KefuMsgType.TEXT, cb.openid,
                        new JSONObject().fluentPut("content", content));
                    msg.setAppid(cb.appid);
                    msg.setAccountId(wxAccountService.accountIdOf(cb.appid));
                    msg.setUserId(cb.userId);
                    wxMsgService.addWxMsg(msg);
                } catch (Exception e) {
                    log.warn("[扫码回调] 消息已发出但记录失败 userId={}", cb.userId, e);
                }
            }
        }, DEFAULT_RETRY_DELAYS_MS);
    }

    ScanCallbackService(Actions actions, long[] retryDelaysMs) {
        this.actions = actions;
        this.retryDelaysMs = retryDelaysMs.clone();
        this.scheduler = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "scan-callback");
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdown();
    }

    /**
     * 提交一次回调，立即返回。
     *
     * @param config 生成码时存的 {event, callbackUrl, bizParams}
     */
    public void dispatch(String appid, String openid, String token, String userId, String nickname,
                         String headimgurl, boolean subscribe, String secret, JSONObject config) {
        Callback cb = new Callback();
        cb.appid = appid;
        cb.openid = openid;
        cb.userId = userId;
        cb.url = config.getString("callbackUrl");
        cb.secret = secret;
        if (!StringUtils.hasText(userId) || !StringUtils.hasText(secret) || !StringUtils.hasText(cb.url)) {
            // 拿不到 user_id（微信资料拉取失败）或公众号没有推送密钥，回调了也没法处理
            log.error("[扫码回调] 缺少必要信息，不回调 appid={} token={} userId={} secretConfigured={}",
                appid, token, userId, StringUtils.hasText(secret));
            scheduler.execute(() -> safeSend(cb, FAILURE_REPLY));
            return;
        }
        String bizParams = config.getString("bizParams");
        JSONObject biz = StringUtils.hasText(bizParams)
            ? JSON.parseObject(bizParams, Feature.OrderedField) : new JSONObject(true);
        cb.body = buildBody(config.getString("event"), token, userId, nickname, headimgurl, subscribe, biz);
        scheduler.execute(() -> attempt(cb, 0));
    }

    private void attempt(Callback cb, int retried) {
        Outcome outcome = post(cb);
        if (outcome.retryable) {
            if (retried < retryDelaysMs.length) {
                log.warn("[扫码回调] 第 {} 次失败，{}ms 后重试 url={} userId={}：{}",
                    retried + 1, retryDelaysMs[retried], cb.url, cb.userId, outcome.reason);
                scheduler.schedule(() -> attempt(cb, retried + 1), retryDelaysMs[retried], TimeUnit.MILLISECONDS);
            } else {
                log.error("[扫码回调] 重试 {} 次仍失败，放弃 url={} userId={}：{}",
                    retryDelaysMs.length, cb.url, cb.userId, outcome.reason);
                safeSend(cb, FAILURE_REPLY);
            }
            return;
        }
        if (outcome.response == null) {
            log.error("[扫码回调] 业务方拒绝，不重试 url={} userId={}：{}", cb.url, cb.userId, outcome.reason);
            return;
        }
        handleResponse(cb, outcome.response);
    }

    private void handleResponse(Callback cb, JSONObject response) {
        Integer code = response.getInteger("code");
        JSONObject data = response.getJSONObject("data");
        String reply = data == null ? null : data.getString("reply");
        if (code != null && code == 200) {
            String grantClientCode = data == null ? null : data.getString("grantClientCode");
            // 只认 JSON true：别的值（字符串 "true"、1）一律当 false，避免误把别人的默认应用改掉
            boolean grantAsDefault = data != null && Boolean.TRUE.equals(data.get("grantAsDefault"));
            if (StringUtils.hasText(grantClientCode)) {
                try {
                    actions.grant(cb.userId, grantClientCode.trim(), grantAsDefault);
                } catch (Exception e) {
                    log.error("[扫码回调] 开通应用失败 userId={} clientCode={}", cb.userId, grantClientCode, e);
                }
            }
            log.info("[扫码回调] 成功 url={} userId={} grant={} asDefault={}",
                cb.url, cb.userId, grantClientCode, grantAsDefault);
            sendReply(cb, reply);
        } else if (code != null && code == 400) {
            log.info("[扫码回调] 业务方不予处理 url={} userId={}", cb.url, cb.userId);
            sendReply(cb, reply);
        } else {
            log.error("[扫码回调] 业务方返回 code={} msg={}，不重试 url={} userId={}",
                code, response.getString("msg"), cb.url, cb.userId);
        }
    }

    private void sendReply(Callback cb, String reply) {
        if (!StringUtils.hasText(reply)) {
            return;
        }
        // 扫码人可能还没把小程序关联到服务号：给门户入口链接带上关联凭据，点进去登录时补上
        try {
            reply = appendLinkToken(reply, actions.linkToken(cb.userId));
        } catch (Exception e) {
            log.warn("[扫码回调] 签发关联凭据失败，消息照发不带 linkToken userId={}", cb.userId, e);
        }
        if (reply.getBytes(StandardCharsets.UTF_8).length > MAX_REPLY_BYTES) {
            // 契约约定 ≤ 2048 字节，超了微信会拒，照发并留日志方便对方排查
            log.warn("[扫码回调] reply 超过 {} 字节 userId={}", MAX_REPLY_BYTES, cb.userId);
        }
        safeSend(cb, reply);
    }

    private void safeSend(Callback cb, String content) {
        try {
            actions.sendText(cb, content);
        } catch (Exception e) {
            log.warn("[扫码回调] 回复扫码人失败 userId={}", cb.userId, e);
        }
    }

    /** 单次 POST 的结果：retryable 要重试；response 非空表示拿到了业务响应 */
    static class Outcome {
        final boolean retryable;
        final JSONObject response;
        final String reason;

        Outcome(boolean retryable, JSONObject response, String reason) {
            this.retryable = retryable;
            this.response = response;
            this.reason = reason;
        }
    }

    private Outcome post(Callback cb) {
        HttpURLConnection conn = null;
        try {
            long ts = System.currentTimeMillis() / 1000;
            String nonce = randomNonce();
            String signature = sign(cb.secret, String.valueOf(ts), nonce, cb.body);

            conn = (HttpURLConnection) new URL(cb.url).openConnection();
            // 不跟随跳转：白名单校验的是 callbackUrl 本身，跳转出去就绕过了
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("X-Timestamp", String.valueOf(ts));
            conn.setRequestProperty("X-Nonce", nonce);
            conn.setRequestProperty("X-Signature", signature);
            conn.setFixedLengthStreamingMode(cb.body.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(cb.body);
            }

            int status = conn.getResponseCode();
            if (status >= 500) {
                return new Outcome(true, null, "HTTP " + status);
            }
            if (status < 200 || status >= 300) {
                return new Outcome(false, null, "HTTP " + status);
            }
            String text;
            try (InputStream in = conn.getInputStream()) {
                text = readLimited(in);
            }
            JSONObject json;
            try {
                json = JSON.parseObject(text);
            } catch (Exception e) {
                json = null;
            }
            if (json == null) {
                return new Outcome(false, null, "响应不是 JSON");
            }
            return new Outcome(false, json, null);
        } catch (IOException e) {
            // 连接失败、超时
            return new Outcome(true, null, e.getClass().getSimpleName() + ": " + e.getMessage());
        } catch (Exception e) {
            return new Outcome(false, null, e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = in.read(chunk)) != -1) {
            if (buf.size() + n > MAX_RESPONSE_BYTES) {
                throw new IOException("响应超过 " + MAX_RESPONSE_BYTES + " 字节");
            }
            buf.write(chunk, 0, n);
        }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    // ---------------- 契约相关的纯函数，单测直接测 ----------------

    /**
     * 给 reply 里每个指向门户 pages/clientEntry 的 data-miniprogram-path 追加 {@code &linkToken=}。
     * 其他小程序路径、已经带了 linkToken 的不动；token 为空原样返回。
     */
    static String appendLinkToken(String reply, String token) {
        if (reply == null || !StringUtils.hasText(token)) {
            return reply;
        }
        Matcher m = PORTAL_ENTRY_PATH.matcher(reply);
        StringBuffer out = new StringBuffer(reply.length() + 96);
        while (m.find()) {
            String path = m.group(2);
            String replaced = path.contains("linkToken=") ? path : path + "&linkToken=" + token;
            m.appendReplacement(out, Matcher.quoteReplacement(m.group(1) + replaced + m.group(3)));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** 回调请求体：字段顺序固定，空昵称/头像给空串，无空格无换行 */
    static byte[] buildBody(String event, String token, String userId, String nickname, String headimgurl,
                            boolean subscribe, JSONObject bizParams) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("event", event);
        body.put("token", token);
        body.put("userId", userId);
        body.put("nickname", nickname == null ? "" : nickname);
        body.put("headimgurl", headimgurl == null ? "" : headimgurl);
        body.put("subscribe", subscribe);
        body.put("bizParams", bizParams == null ? new JSONObject(true) : bizParams);
        return JSON.toJSONString(body).getBytes(StandardCharsets.UTF_8);
    }

    /** hex(HMAC_SHA256(key, ts + "\n" + nonce + "\n" + body)) */
    static String sign(String key, String timestamp, String nonce, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + "\n" + nonce + "\n").getBytes(StandardCharsets.UTF_8));
            mac.update(body);
            byte[] digest = mac.doFinal();
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 签名失败", e);
        }
    }

    private static String randomNonce() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        StringBuilder hex = new StringBuilder(32);
        for (byte b : bytes) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    /**
     * 规整运营台填的回调域名白名单：逗号/空白分隔，转小写去重，校验主机名格式。
     *
     * @return 逗号分隔的主机名，空输入返回 null
     * @throws IllegalArgumentException 有不合法的主机名
     */
    public static String normalizeHosts(String input) {
        if (input == null) {
            return null;
        }
        Set<String> hosts = new LinkedHashSet<>();
        for (String part : input.split("[,，\\s]+")) {
            String host = part.trim().toLowerCase();
            if (host.isEmpty()) {
                continue;
            }
            if (host.length() > 253 || !HOST_PATTERN.matcher(host).matches()) {
                throw new IllegalArgumentException("回调域名格式不正确：" + part.trim() + "（只填主机名，如 pco.bleem.site）");
            }
            hosts.add(host);
        }
        return hosts.isEmpty() ? null : String.join(",", hosts);
    }

    static Set<String> parseHosts(String csv) {
        if (!StringUtils.hasText(csv)) {
            return Collections.emptySet();
        }
        return Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty())
            .map(String::toLowerCase).collect(Collectors.toSet());
    }

    /**
     * 校验 callbackUrl：必须 https、不带用户信息、主机名在白名单里（精确匹配）。白名单为空一律拒绝。
     *
     * @return 不通过的原因，通过返回 null
     */
    public static String checkCallbackUrl(String callbackUrl, String allowedHostsCsv) {
        if (!StringUtils.hasText(callbackUrl)) {
            return "callbackUrl 不能为空";
        }
        if (callbackUrl.length() > MAX_CALLBACK_URL_LENGTH) {
            return "callbackUrl 过长";
        }
        URI uri;
        try {
            uri = new URI(callbackUrl);
        } catch (Exception e) {
            return "callbackUrl 格式不正确";
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            return "callbackUrl 必须是 https";
        }
        if (uri.getRawUserInfo() != null || uri.getHost() == null) {
            return "callbackUrl 格式不正确";
        }
        if (!parseHosts(allowedHostsCsv).contains(uri.getHost().toLowerCase())) {
            return "callbackUrl 不在白名单";
        }
        return null;
    }
}
