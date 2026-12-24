package site.bleem.wechat.modules.wx.service.impl;

import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;
import site.bleem.wechat.common.exception.RRException;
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
import site.bleem.wechat.modules.wx.service.WxMiniAuthService;
import site.bleem.wechat.modules.wx.service.WxUserService;

import javax.annotation.PostConstruct;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 见 {@link WxMiniAuthService}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WxMiniAuthServiceImpl implements WxMiniAuthService {

    private static final String JSCODE2SESSION =
            "https://api.weixin.qq.com/sns/jscode2session"
                    + "?appid={appid}&secret={secret}&js_code={code}&grant_type=authorization_code";

    private final WxUserService wxUserService;
    private final WxAccountService wxAccountService;
    private final SysClientUserAuthService authService;
    private final ClientTokenSigner tokenSigner;
    private final MediaStoreService mediaStoreService;
    private final MinioProperties minioProperties;
    private final WxHttpProxyProperties httpProxy;
    private final MiniLinkTokenCodec linkTokenCodec;

    /** 头像在对象存储里的顶层目录 */
    private static final String AVATAR_DIR = "avatar";
    /** chooseAvatar 给的是压缩过的图，正常几十 KB，2MB 足够 */
    private static final long AVATAR_MAX_BYTES = 2L * 1024 * 1024;
    /** wx_user.nickname 是 varchar(50)，type="nickname" 的输入框本身也不长 */
    private static final int NICKNAME_MAX_LENGTH = 32;

    /** jscode2session 不经 WxMpService，单独按出站代理配置建（小程序也可能开了 IP 白名单） */
    private RestTemplate restTemplate;

    @PostConstruct
    void initRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setProxy(httpProxy.toProxy());
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(10000);
        this.restTemplate = new RestTemplate(factory);
    }

    @Override
    public String code2Openid(String miniAppid, String code) {
        if (!StringUtils.hasText(miniAppid) || !StringUtils.hasText(code)) {
            throw new RRException("miniAppid 与 code 不能为空");
        }
        WxAccount account = wxAccountService.getByMiniAppid(miniAppid);
        String miniSecret = account == null ? null : account.getMiniSecret();
        if (!StringUtils.hasText(miniSecret)) {
            throw new RRException("小程序 " + miniAppid
                    + " 未配置 AppSecret，请在运营台「选择工作公众号 → 配置」里填写");
        }
        String body;
        try {
            body = restTemplate.getForObject(JSCODE2SESSION, String.class, miniAppid, miniSecret, code);
        } catch (Exception e) {
            log.error("[小程序登录] jscode2session 调用失败", e);
            throw new RRException("微信登录失败，请稍后重试");
        }
        JSONObject json = JSONObject.parseObject(body);
        if (json == null) {
            throw new RRException("微信登录返回为空");
        }
        Integer errcode = json.getInteger("errcode");
        if (errcode != null && errcode != 0) {
            log.warn("[小程序登录] jscode2session 返回错误: {}", body);
            throw new RRException("微信登录失败：" + json.getString("errmsg"));
        }
        String openid = json.getString("openid");
        if (!StringUtils.hasText(openid)) {
            throw new RRException("微信登录失败：未取得 openid");
        }
        return openid;
    }

    @Override
    public WxUser findLinkedFan(String miniAppid, String miniOpenid) {
        if (!StringUtils.hasText(miniAppid) || !StringUtils.hasText(miniOpenid)) return null;
        return wxUserService.getOne(new QueryWrapper<WxUser>()
                .eq("mini_appid", miniAppid)
                .eq("mini_openid", miniOpenid), false);
    }

    @Override
    public Map<String, Object> login(String miniAppid, String code, String defaultCode, String linkToken) {
        String miniOpenid = code2Openid(miniAppid, code);
        WxUser fan = findLinkedFan(miniAppid, miniOpenid);

        // 还没关联、但服务号消息带来了关联凭据：先补上关联
        if (fan == null && StringUtils.hasText(linkToken)) {
            fan = linkByToken(miniAppid, miniOpenid, linkToken);
        }

        // 未关联服务号：不建档，appCodes 为空
        if (fan == null) {
            return notLinkedView(miniAppid, miniOpenid);
        }

        // 自助开通：仅已关联用户、仅 code 登录生效。前端已校验 code 属于本小程序挂载的应用
        if (StringUtils.hasText(defaultCode)) {
            try {
                authService.claimDefault(fan.getUserId(), defaultCode);
            } catch (Exception e) {
                log.warn("[小程序登录] 自助开通失败 openid={} code={}", miniOpenid, defaultCode, e);
            }
        }

        authService.touchLastLogin(fan.getUserId());
        return linkedView(miniAppid, miniOpenid, fan);
    }

    @Override
    public Map<String, Object> updateProfile(String miniAppid, String code, String nickname,
                                              String userPhone, String headimgurl, boolean cancelled) {
        if (!cancelled) {
            if (nickname != null) {
                nickname = nickname.trim();
                if (nickname.length() > NICKNAME_MAX_LENGTH) {
                    throw new RRException("昵称不能超过 " + NICKNAME_MAX_LENGTH + " 个字");
                }
            }
            // 接口无鉴权，不能让人随便填一个外链当头像，只认我们自己存过的地址
            if (StringUtils.hasText(headimgurl)
                    && !headimgurl.startsWith(minioProperties.publicUrl(AVATAR_DIR + "/"))) {
                throw new RRException("头像地址无效，请重新选择头像");
            }
        }
        String miniOpenid = code2Openid(miniAppid, code);
        WxUser fan = findLinkedFan(miniAppid, miniOpenid);
        if (fan == null) {
            // 没关联就没有 wx_user 可写。按未关联处理，前端会拦去引导页
            return notLinkedView(miniAppid, miniOpenid);
        }

        UpdateWrapper<WxUser> update = new UpdateWrapper<WxUser>().eq("user_id", fan.getUserId());
        if (!cancelled) {
            if (StringUtils.hasText(nickname)) update.set("nickname", nickname);
            if (userPhone != null) update.set("phone", userPhone);
            if (StringUtils.hasText(headimgurl)) update.set("headimgurl", headimgurl);
        }
        update.set("profile_filled", true);
        wxUserService.update(update);

        WxUser fresh = wxUserService.getByOpenid(fan.getOpenid());
        return linkedView(miniAppid, miniOpenid, fresh != null ? fresh : fan);
    }

    @Override
    public Map<String, Object> uploadAvatar(String miniAppid, String code, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new RRException("请选择头像");
        }
        if (file.getSize() > AVATAR_MAX_BYTES) {
            throw new RRException("头像不能超过 2MB");
        }
        if (!mediaStoreService.isAvailable()) {
            log.warn("[小程序资料] 对象存储未配置，无法保存头像");
            throw new RRException("暂不支持上传头像");
        }
        String miniOpenid = code2Openid(miniAppid, code);
        WxUser fan = findLinkedFan(miniAppid, miniOpenid);
        if (fan == null) {
            throw new RRException("尚未关联服务号", 403);
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new RRException("读取头像失败");
        }
        // 按文件头判断格式，不信任文件名和 Content-Type
        String ext = imageExt(bytes);
        if (ext == null) {
            throw new RRException("头像只支持 JPG、PNG、WEBP 图片");
        }
        String url = mediaStoreService.upload(AVATAR_DIR, wxAccountService.appidOf(fan.getAccountId()),
                new ByteArrayInputStream(bytes), bytes.length, "image/" + ("jpg".equals(ext) ? "jpeg" : ext), ext);
        if (url == null) {
            throw new RRException("头像上传失败，请稍后重试");
        }
        Map<String, Object> result = new LinkedHashMap<>(2);
        result.put("url", url);
        return result;
    }

    /** 由文件头识别 jpg / png / webp，其余返回 null */
    private static String imageExt(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "jpg";
        }
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "png";
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "webp";
        }
        return null;
    }

    @Override
    public Map<String, Object> issueClientToken(String miniAppid, String code, String clientCode) {
        if (!StringUtils.hasText(clientCode)) {
            throw new RRException("clientCode 不能为空");
        }
        String miniOpenid = code2Openid(miniAppid, code);
        WxUser fan = findLinkedFan(miniAppid, miniOpenid);
        if (fan == null) {
            throw new RRException("尚未关联服务号，无法进入应用", 403);
        }
        if (!authService.hasAccess(fan.getUserId(), clientCode)) {
            throw new RRException("未开通该应用，请联系管理员", 403);
        }

        Map<String, Object> extra = new LinkedHashMap<>();
        if (StringUtils.hasText(fan.getNickname())) extra.put("nickname", fan.getNickname());
        if (StringUtils.hasText(fan.getPhone())) extra.put("phone", fan.getPhone());
        if (StringUtils.hasText(fan.getHeadimgurl())) extra.put("avatar", fan.getHeadimgurl());

        return tokenSigner.issue(clientCode, fan.getUserId(), miniOpenid, miniAppid, extra);
    }

    /**
     * 按 linkToken 把小程序 openid 写进凭据指向的 wx_user。调用方已确认这个 openid 还没关联。
     *
     * 和 MiniLinkService.link 同样的一对一规则：那一行已关联了别的小程序 openid，或者
     * uk_mini_openid 撞上（并发下这个 openid 刚被写到别的行），都拒绝。不要求粉丝仍在关注：
     * 凭据是 wechat-admin 自己签给这个粉丝的，身份已经确定。
     *
     * @return 关联后的粉丝；凭据无效或冲突返回 null（只记日志）
     */
    private WxUser linkByToken(String miniAppid, String miniOpenid, String linkToken) {
        String userId = linkTokenCodec.verify(linkToken);
        if (userId == null) {
            log.info("[小程序关联凭据] 无效或已过期，忽略 miniOpenid={}", miniOpenid);
            return null;
        }
        WxUser target = wxUserService.getById(userId);
        WxAccount account = wxAccountService.getByMiniAppid(miniAppid);
        if (target == null || account == null || !Objects.equals(account.getAccountId(), target.getAccountId())) {
            log.warn("[小程序关联凭据] 粉丝不存在或不属于小程序 {} 的服务号 userId={}", miniAppid, userId);
            return null;
        }
        if (StringUtils.hasText(target.getMiniOpenid())) {
            log.warn("[小程序关联凭据] 冲突：粉丝 {} 已关联小程序 openid {}，本次 {}",
                    userId, target.getMiniOpenid(), miniOpenid);
            return null;
        }

        Date now = new Date();
        boolean ok;
        try {
            ok = wxUserService.update(new UpdateWrapper<WxUser>()
                    .eq("user_id", userId)
                    .isNull("mini_openid")
                    .set("mini_appid", miniAppid)
                    .set("mini_openid", miniOpenid)
                    .set("mini_link_time", now));
        } catch (DuplicateKeyException e) {
            log.warn("[小程序关联凭据] 冲突：小程序 openid {} 已关联别的粉丝", miniOpenid);
            return null;
        }
        if (!ok) {
            // 并发下另一个请求先写了这一行
            log.warn("[小程序关联凭据] 写库未生效 userId={} miniOpenid={}", userId, miniOpenid);
            return findLinkedFan(miniAppid, miniOpenid);
        }
        log.info("[小程序关联凭据] 完成 miniOpenid={} → userId={}", miniOpenid, userId);
        try {
            // 迁移时还没关联的人，按小程序 openid 记的旧授权在这里改挂过来（同 MiniLinkService.link）
            authService.adoptMiniOpenidRows(miniOpenid, userId);
        } catch (Exception e) {
            log.error("[小程序关联凭据] 旧授权改挂失败 miniOpenid={} userId={}", miniOpenid, userId, e);
        }
        target.setMiniAppid(miniAppid);
        target.setMiniOpenid(miniOpenid);
        target.setMiniLinkTime(now);
        return target;
    }

    /** 未关联视图：appCodes 为空，不下发其他信息 */
    private Map<String, Object> notLinkedView(String miniAppid, String miniOpenid) {
        WxAccount account = wxAccountService.getByMiniAppid(miniAppid);
        Map<String, Object> view = new LinkedHashMap<>(6);
        view.put("serviceLinked", false);
        // 新字段：对外标识
        view.put("accountId", account != null ? account.getAccountId() : null);
        // 未关联时没有 wx_user，拿不到 userId，不下发
        // 旧字段保留：过渡期前端可能仍在读
        view.put("miniAppid", miniAppid);
        view.put("miniOpenid", miniOpenid);
        view.put("appCodes", new ArrayList<String>());
        return view;
    }

    /** 已关联视图：资料来自 wx_user，应用来自 sys_client_user_auth */
    private Map<String, Object> linkedView(String miniAppid, String miniOpenid, WxUser fan) {
        List<SysClientUserAuth> auths = authService.listEnabled(fan.getUserId());
        List<String> appCodes = new ArrayList<>();
        String defaultCode = "";
        for (SysClientUserAuth a : auths) {
            if (StringUtils.hasText(a.getClientCode())) {
                appCodes.add(a.getClientCode());
                if (Boolean.TRUE.equals(a.getIsDefault())) {
                    defaultCode = a.getClientCode();
                }
            }
        }
        // 默认应用必须仍在可见范围内
        if (!appCodes.contains(defaultCode)) {
            defaultCode = "";
        }

        WxAccount account = wxAccountService.getByMiniAppid(miniAppid);
        Map<String, Object> view = new LinkedHashMap<>(14);
        view.put("serviceLinked", true);
        // 新字段：对外标识
        view.put("accountId", account != null ? account.getAccountId() : null);
        view.put("userId", fan.getUserId());
        // 旧字段保留：过渡期前端可能仍在读
        view.put("miniAppid", miniAppid);
        view.put("miniOpenid", miniOpenid);
        view.put("nickname", fan.getNickname());
        view.put("headimgurl", fan.getHeadimgurl());
        view.put("userPhone", fan.getPhone());
        view.put("appCodes", appCodes);
        view.put("defaultCode", defaultCode);
        view.put("needProfile", !Boolean.TRUE.equals(fan.getProfileFilled()));
        return view;
    }
}
