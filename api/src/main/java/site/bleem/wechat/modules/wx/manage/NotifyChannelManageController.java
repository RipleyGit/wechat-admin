package site.bleem.wechat.modules.wx.manage;

import site.bleem.wechat.common.annotation.CurrentAccountId;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.modules.wx.service.impl.NotifyServiceImpl;
import site.bleem.wechat.common.exception.RRException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import com.alibaba.fastjson.JSONObject;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.wx.controller.ChannelInfoController;
import site.bleem.wechat.modules.wx.entity.NotifyChannel;
import site.bleem.wechat.modules.wx.entity.NotifyLog;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.service.NotifyService;
import site.bleem.wechat.modules.wx.service.WxUserService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 消息推送通道-管理后台
 *
 * 网关入口在 NotifyGatewayController（/notify/**，不走登录拦截）。
 * 这里是配置和手动发，都在 /manage/** 下面，走 Shiro。
 * 推送密钥是公众号级的，在公众号配置里生成，见 WxAccountConfigController。
 */
@RestController
@RequestMapping("/manage/notifyChannel")
@RequiredArgsConstructor
@Api(tags = {"消息推送通道-管理后台"})
public class NotifyChannelManageController {
    private final NotifyService notifyService;
    private final WxUserService wxUserService;
    private final WxAccountService wxAccountService;
    private final RedisTemplate<String, Object> redisTemplate;

    /**
     * 列表
     */
    @GetMapping("/list")
    @RequiresPermissions("wx:notifychannel:list")
    @ApiOperation(value = "列表")
    public R list(@CurrentAccountId String accountId, @RequestParam Map<String, Object> params) {
        params.remove("appid");
        params.put("accountId", accountId);
        PageUtils page = notifyService.queryPage(params);
        if (page.getList() != null) {
            for (Object row : page.getList()) {
                if (row instanceof NotifyChannel) recipientToView((NotifyChannel) row);
            }
        }
        return R.ok().put(page);
    }

    /**
     * 信息
     */
    @GetMapping("/info/{id}")
    @RequiresPermissions("wx:notifychannel:info")
    @ApiOperation(value = "详情")
    public R info(@CurrentAccountId String accountId, @PathVariable("id") Long id) {
        NotifyChannel channel = notifyService.getById(id);
        if (!belongsTo(channel, accountId)) {
            return R.ok().put((Object) null);
        }
        recipientToView(channel);
        return R.ok().put(channel);
    }

    /**
     * 生成通道模板二维码的 token
     *
     * 二维码指向 /channel-info/{token}，扫码看到模板 ID、模板正文和字段映射。
     * 通道数据不敏感，给和查看详情一样的权限即可。
     */
    @GetMapping("/{id}/qrcode")
    @RequiresPermissions("wx:notifychannel:info")
    @ApiOperation(value = "生成通道模板二维码")
    public R qrcode(@CurrentAccountId String accountId, @PathVariable("id") Long id) {
        NotifyChannel channel = notifyService.getById(id);
        if (!belongsTo(channel, accountId)) {
            return R.error("通道不存在");
        }
        String token = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(ChannelInfoController.TOKEN_KEY + token, id,
            ChannelInfoController.TOKEN_TTL);
        return R.ok().put(Collections.singletonMap("token", token));
    }

    /**
     * 保存
     */
    @PostMapping("/save")
    @RequiresPermissions("wx:notifychannel:save")
    @ApiOperation(value = "保存")
    public R save(@CurrentAccountId String accountId, @RequestBody NotifyChannel channel) {
        // 归属一律用 Cookie 里的公众号，不信请求体，避免往别的公众号名下塞通道
        channel.setAccountId(accountId);
        channel.setAppid(wxAccountService.appidOf(accountId));
        channel.setId(null);
        R invalid = validate(channel);
        if (invalid != null) {
            return invalid;
        }
        if (notifyService.getByCode(accountId, channel.getCode()) != null) {
            return R.error("通道标识[" + channel.getCode() + "]已存在");
        }
        normalize(channel);
        recipientFromForm(channel);
        notifyService.save(channel);

        return R.ok();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @RequiresPermissions("wx:notifychannel:update")
    @ApiOperation(value = "修改")
    public R update(@CurrentAccountId String accountId, @RequestBody NotifyChannel channel) {
        NotifyChannel exists = notifyService.getById(channel.getId());
        if (!belongsTo(exists, accountId)) {
            return R.error("通道不存在");
        }
        channel.setAccountId(accountId);
        channel.setAppid(exists.getAppid());
        // code 是网关地址的一部分，改了等于换地址，调用方那边会静默失败，不给改
        channel.setCode(exists.getCode());
        // 没传的字段沿用库里的值，不能拿新建时的默认值去填：
        // 否则一个不带 enabled 的请求会把停用的通道重新启用，不带 gatewayEnabled 会把网关关掉
        keepUnset(channel, exists);
        R invalid = validate(channel);
        if (invalid != null) {
            return invalid;
        }
        recipientFromForm(channel);
        notifyService.updateById(channel);

        return R.ok();
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @RequiresPermissions("wx:notifychannel:delete")
    @ApiOperation(value = "删除")
    public R delete(@CurrentAccountId String accountId, @RequestBody Long[] ids) {
        for (Long id : ids) {
            if (!belongsTo(notifyService.getById(id), accountId)) {
                return R.error("通道不存在");
            }
        }
        notifyService.removeByIds(Arrays.asList(ids));

        return R.ok();
    }

    /**
     * 预览渲染结果
     *
     * 不落日志、不发消息。变量给空就用通道最近一次收到的 payload，
     * 省得运营为了看一眼文案自己手敲一遍变量。
     */
    @PostMapping("/preview")
    @RequiresPermissions("wx:notifychannel:info")
    @ApiOperation(value = "预览渲染结果")
    public R preview(@CurrentAccountId String accountId, @RequestBody JSONObject body) {
        Long id = body.getLong("id");
        NotifyChannel channel = id == null ? null : notifyService.getById(id);
        if (id != null && !belongsTo(channel, accountId)) {
            return R.error("通道不存在");
        }
        String template = body.getString("contentTemplate");
        JSONObject vars = body.getJSONObject("vars");
        if (vars == null || vars.isEmpty()) {
            vars = channel == null || channel.getLastPayload() == null ? new JSONObject() : channel.getLastPayload();
        }

        Map<String, Object> data = new HashMap<>();
        data.put("content", notifyService.render(template, vars));
        data.put("vars", vars);
        return R.ok().put(data);
    }

    /**
     * 手动发送
     */
    @PostMapping("/send")
    @RequiresPermissions("wx:notifychannel:send")
    @ApiOperation(value = "手动发送")
    public R send(@CurrentAccountId String accountId, @RequestBody JSONObject body) {
        NotifyChannel channel = notifyService.getById(body.getLong("id"));
        if (!belongsTo(channel, accountId)) {
            return R.error("通道不存在");
        }
        // 停用的通道手动也不让发：停用就是「先别发了」，页面上绕过去就没意义了
        if (!Boolean.TRUE.equals(channel.getEnabled())) {
            return R.error("通道已停用，请先启用");
        }
        JSONObject vars = body.getJSONObject("vars");
        NotifyLog result = notifyService.dispatch(channel,
                vars == null ? new JSONObject() : vars, NotifyLog.SOURCE_MANUAL);

        Map<String, Object> data = new HashMap<>();
        data.put("recipientCount", result.getRecipientCount());
        data.put("successCount", result.getSuccessCount());
        data.put("failCount", result.getFailCount());
        data.put("content", result.getContent());
        data.put("errorMsg", result.getErrorMsg());
        return R.ok().put(data);
    }

    /**
     * 推送记录
     */
    @GetMapping("/logs")
    @RequiresPermissions("wx:notifychannel:list")
    @ApiOperation(value = "推送记录")
    public R logs(@CurrentAccountId String accountId, @RequestParam Map<String, Object> params) {
        params.remove("appid");
        params.put("accountId", accountId);
        PageUtils page = notifyService.queryLogPage(params);

        return R.ok().put(page);
    }

    /**
     * 通道归属校验
     *
     * getById 是全表查，不带 appid 条件，多公众号下不校验就能改到别人的通道。
     */
    private boolean belongsTo(NotifyChannel channel, String accountId) {
        return channel != null && channel.getAccountId() != null && channel.getAccountId().equals(accountId);
    }

    /**
     * 「指定粉丝」对外显示 user_id：业务列 recipient_user_ids 直接给前端（放在 recipientValue 里，
     * 页面就编辑这一个字段）。迁移前的旧通道只有 openid 时，现场换成 user_id
     */
    private void recipientToView(NotifyChannel channel) {
        if (channel == null || !NotifyChannel.RECIPIENT_TYPE_OPENID.equals(channel.getRecipientType())) {
            return;
        }
        if (!StringUtils.hasText(channel.getRecipientUserIds())) {
            List<String> openids = NotifyServiceImpl.splitRecipients(channel.getRecipientValue());
            Map<String, String> userIdByOpenid = wxUserService.userIdsByOpenids(openids);
            channel.setRecipientUserIds(openids.stream()
                    .map(o -> userIdByOpenid.getOrDefault(o, o))
                    .collect(Collectors.joining(",")));
        }
        channel.setRecipientValue(channel.getRecipientUserIds());
    }

    /**
     * 表单里的收件人（user_id；旧页面可能填 openid）按当前公众号查出粉丝，
     * 写 recipient_user_ids（业务读它）并同步 recipient_value（openid）。找不到的直接报错
     */
    private void recipientFromForm(NotifyChannel channel) {
        if (!NotifyChannel.RECIPIENT_TYPE_OPENID.equals(channel.getRecipientType())) {
            channel.setRecipientUserIds(null);
            return;
        }
        // 页面编辑的是 recipientValue；recipientUserIds 可能是列表接口回显后原样带回的旧值，只作兜底
        String raw = StringUtils.hasText(channel.getRecipientValue())
                ? channel.getRecipientValue() : channel.getRecipientUserIds();
        List<String> tokens = NotifyServiceImpl.splitRecipients(raw);
        Map<String, WxUser> fanByToken = new LinkedHashMap<>();
        if (!tokens.isEmpty()) {
            for (WxUser fan : wxUserService.list(new QueryWrapper<WxUser>()
                    .eq("account_id", channel.getAccountId())
                    .and(w -> w.in("user_id", tokens).or().in("openid", tokens)))) {
                fanByToken.put(fan.getUserId(), fan);
                fanByToken.put(fan.getOpenid(), fan);
            }
        }
        List<String> missing = tokens.stream().filter(t -> !fanByToken.containsKey(t)).collect(Collectors.toList());
        if (!missing.isEmpty()) {
            throw new RRException("以下粉丝不存在：" + String.join(", ", missing));
        }
        List<WxUser> fans = tokens.stream().map(fanByToken::get).distinct().collect(Collectors.toList());
        channel.setRecipientUserIds(fans.stream().map(WxUser::getUserId).collect(Collectors.joining(",")));
        channel.setRecipientValue(fans.stream().map(WxUser::getOpenid).collect(Collectors.joining(",")));
    }

    /**
     * 存之前把不合法的组合挡掉
     *
     * 这些组合存下去不会报错，但会在真正推送的时候才炸，那时候是调用方看到失败，排查得绕一圈。
     */
    private R validate(NotifyChannel channel) {
        if (!StringUtils.hasText(channel.getCode())) {
            return R.error("通道标识不能为空");
        }
        if (!channel.getCode().matches("[a-zA-Z0-9_-]{1,64}")) {
            // code 直接拼进 URL，限死字符集，免得出现要转义的地址
            return R.error("通道标识只能用字母、数字、下划线和短横线");
        }
        if (!StringUtils.hasText(channel.getName())) {
            return R.error("通道名称不能为空");
        }
        if (!StringUtils.hasText(channel.getRecipientValue())) {
            return R.error("收件人不能为空");
        }
        boolean passthrough = NotifyChannel.CONTENT_MODE_PASSTHROUGH.equals(channel.getContentMode());
        boolean template = NotifyChannel.SEND_TYPE_TEMPLATE.equals(channel.getSendType());
        if (passthrough && template) {
            // 模板消息是按字段填值的，没有「整段文案」这个位置可以透传
            return R.error("模板消息不支持透传模式，请改用渲染模式");
        }
        if (!passthrough && !StringUtils.hasText(channel.getContentTemplate()) && !template) {
            return R.error("渲染模式下文案不能为空");
        }
        if (template && !StringUtils.hasText(channel.getTemplateId())) {
            return R.error("模板消息需要填写模板 ID");
        }

        return null;
    }

    private void keepUnset(NotifyChannel channel, NotifyChannel exists) {
        if (channel.getEnabled() == null) {
            channel.setEnabled(exists.getEnabled());
        }
        if (channel.getGatewayEnabled() == null) {
            channel.setGatewayEnabled(exists.getGatewayEnabled());
        }
        if (!StringUtils.hasText(channel.getSendType())) {
            channel.setSendType(exists.getSendType());
        }
        if (!StringUtils.hasText(channel.getRecipientType())) {
            channel.setRecipientType(exists.getRecipientType());
        }
        if (!StringUtils.hasText(channel.getContentMode())) {
            channel.setContentMode(exists.getContentMode());
        }
    }

    /**
     * 新建时补默认值
     *
     * 页面上没填的字段不能留 NULL：这几列在库里是 NOT NULL，
     * 而且严格模式下 INSERT 会直接失败。
     */
    private void normalize(NotifyChannel channel) {
        // 默认不开放网关：同一个公众号的通道共用推送密钥，新通道要显式打开才能被外部触发
        if (channel.getGatewayEnabled() == null) {
            channel.setGatewayEnabled(false);
        }
        if (channel.getEnabled() == null) {
            channel.setEnabled(true);
        }
        if (!StringUtils.hasText(channel.getSendType())) {
            channel.setSendType(NotifyChannel.SEND_TYPE_KEFU);
        }
        if (!StringUtils.hasText(channel.getRecipientType())) {
            channel.setRecipientType(NotifyChannel.RECIPIENT_TYPE_TAG);
        }
        if (!StringUtils.hasText(channel.getContentMode())) {
            channel.setContentMode(NotifyChannel.CONTENT_MODE_RENDER);
        }
    }
}
