package site.bleem.wechat.modules.wx.controller;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.parser.Feature;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.mp.bean.result.WxMpQrCodeTicket;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.wx.entity.WxAccount;
import site.bleem.wechat.modules.wx.service.ScanCallbackService;
import site.bleem.wechat.modules.wx.service.ScanSessionService;
import site.bleem.wechat.modules.wx.service.WxAccountService;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 扫码识别用户。
 *
 * 二维码是微信的带参数临时二维码，不是普通网址二维码：用户用微信扫，
 * 未关注会被微信原生引导到该公众号的关注页，关注后才会收到 subscribe 事件；
 * 已关注直接触发 SCAN 事件。两种情况都由 ScanSessionService 记下身份，
 * 调用方拿 token 轮询 /wx/scan/result 取结果。POST /wx/scan/qrcode 生成的码另外在扫码后
 * 签名回调调用方（ScanCallbackService）。
 *
 * 鉴权复用公众号推送密钥，路径在 /wx/** 下（Shiro 匿名）。
 */
@Slf4j
@RestController
@RequestMapping("/scan")
@RequiredArgsConstructor
public class ScanQrcodeController {

    private final WxAccountService wxAccountService;
    private final WxMpService wxMpService;
    private final RedisTemplate<String, Object> redisTemplate;

    /**
     * 生成扫码二维码，返回 base64 图片和轮询用的 token
     */
    @GetMapping("/qrcode")
    public R qrcode(@RequestHeader(value = "X-Notify-Secret", required = false) String secret) {
        WxAccount account = wxAccountService.getByNotifySecret(secret);
        if (account == null) {
            log.warn("[扫码] 鉴权失败");
            return R.error(401, "invalid notify secret");
        }
        return issue(account, null);
    }

    /**
     * 生成带回调的扫码二维码（扫码绑定）。
     *
     * 请求体 {event, callbackUrl, bizParams}：event 是 ^[a-z_]{1,32}$；callbackUrl 必须 https，
     * 主机名在该公众号的回调域名白名单里（白名单为空一律拒绝）；bizParams 是 JSON 对象，序列化后 ≤ 1KB，
     * 不解释、回调时原样带回。三者与 token 同存 Redis，扫码后由 ScanCallbackService 签名回调。
     * 契约见 pco-mgr/docs/商户微信绑定方案.md 4.1。
     */
    @PostMapping("/qrcode")
    public R qrcodeWithCallback(@RequestHeader(value = "X-Notify-Secret", required = false) String secret,
                                @RequestBody(required = false) String body) {
        WxAccount account = wxAccountService.getByNotifySecret(secret);
        if (account == null) {
            log.warn("[扫码] 鉴权失败");
            return R.error(401, "invalid notify secret");
        }

        JSONObject req;
        try {
            req = body == null ? null : JSON.parseObject(body, Feature.OrderedField);
        } catch (Exception e) {
            req = null;
        }
        if (req == null) {
            return R.error(400, "请求体必须是 JSON 对象");
        }

        String event = req.getString("event");
        if (event == null || !ScanCallbackService.EVENT_PATTERN.matcher(event).matches()) {
            return R.error(400, "event 不合法");
        }
        String callbackUrl = req.getString("callbackUrl");
        String urlError = ScanCallbackService.checkCallbackUrl(callbackUrl, account.getScanCallbackHosts());
        if (urlError != null) {
            log.warn("[扫码] 拒绝回调地址 appid={} url={}：{}", account.getAppid(), callbackUrl, urlError);
            return R.error(400, urlError);
        }
        Object biz = req.get("bizParams");
        if (biz == null) {
            biz = new JSONObject(true);
        }
        if (!(biz instanceof JSONObject)) {
            return R.error(400, "bizParams 必须是 JSON 对象");
        }
        String bizJson = JSON.toJSONString(biz);
        if (bizJson.getBytes(StandardCharsets.UTF_8).length > ScanCallbackService.MAX_BIZ_PARAMS_BYTES) {
            return R.error(400, "bizParams 超过 1KB");
        }

        JSONObject callback = new JSONObject(true);
        callback.put("event", event);
        callback.put("callbackUrl", callbackUrl);
        callback.put("bizParams", bizJson);
        return issue(account, callback);
    }

    /** 建微信带参临时码（场景值 scan_<token>），token 与回调配置同存 Redis */
    private R issue(WxAccount account, JSONObject callback) {
        String token = UUID.randomUUID().toString().replace("-", "");
        String scene = ScanSessionService.SCENE_PREFIX + token;
        try {
            wxMpService.switchoverTo(account.getAppid());
            WxMpQrCodeTicket ticket = wxMpService.getQrcodeService()
                .qrCodeCreateTmpTicket(scene, ScanSessionService.EXPIRE_SECONDS);
            String base64 = readTicketImage(ticket);

            Duration ttl = Duration.ofSeconds(ScanSessionService.EXPIRE_SECONDS);
            // 回调配置先写：record 以 token 键为准，不能出现有 token 没回调配置的窗口
            if (callback != null) {
                redisTemplate.opsForValue().set(ScanCallbackService.CALLBACK_KEY + token,
                    callback.toJSONString(), ttl);
            }
            redisTemplate.opsForValue().set(ScanSessionService.TOKEN_KEY + token, account.getAppid(), ttl);

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("token", token);
            data.put("expiresIn", ScanSessionService.EXPIRE_SECONDS);
            data.put("base64", base64);
            return R.ok().put(data);
        } catch (WxErrorException e) {
            log.warn("[扫码] 生成二维码失败 appid={}", account.getAppid(), e);
            return R.error(500, "生成二维码失败：" + e.getError().getErrorMsg());
        }
    }

    /**
     * 轮询扫码结果。未扫码时 status=pending，扫码后返回昵称、openid、头像
     */
    @GetMapping("/result")
    public R result(@RequestHeader(value = "X-Notify-Secret", required = false) String secret,
                    @RequestParam String token) {
        WxAccount account = wxAccountService.getByNotifySecret(secret);
        if (account == null) {
            return R.error(401, "invalid notify secret");
        }

        String tokenKey = ScanSessionService.TOKEN_KEY + token;
        Object owner = redisTemplate.opsForValue().get(tokenKey);
        if (owner == null || !account.getAppid().equals(String.valueOf(owner))) {
            return R.error(400, "二维码不存在或已过期");
        }

        Object cached = redisTemplate.opsForValue().get(ScanSessionService.RESULT_KEY + token);
        if (cached == null) {
            Map<String, Object> pending = new LinkedHashMap<>();
            pending.put("status", "pending");
            return R.ok().put(pending);
        }
        return R.ok().put(JSON.parseObject(String.valueOf(cached)));
    }

    /**
     * 微信返回的二维码图片是临时文件，读成 base64 后直接删掉。
     * 图片是 JPEG，data URL 里写死 image/jpeg，前端可直接放进 img src。
     */
    private String readTicketImage(WxMpQrCodeTicket ticket) throws WxErrorException {
        File file = wxMpService.getQrcodeService().qrCodePicture(ticket);
        try {
            byte[] bytes = Files.readAllBytes(file.toPath());
            return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bytes);
        } catch (Exception e) {
            throw new IllegalStateException("读取二维码图片失败", e);
        } finally {
            if (file != null && !file.delete()) {
                log.warn("[扫码] 临时二维码文件删除失败：{}", file.getAbsolutePath());
            }
        }
    }
}
