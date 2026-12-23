package site.bleem.wechat.modules.mqtt.service.impl;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import me.chanjar.weixin.common.api.WxConsts;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.mp.bean.kefu.WxMpKefuMessage;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import site.bleem.wechat.modules.mqtt.dao.MqttForwardRuleMapper;
import site.bleem.wechat.modules.mqtt.dao.MqttSubscriptionMapper;
import site.bleem.wechat.modules.mqtt.dto.MqttForwardStatus;
import site.bleem.wechat.modules.mqtt.entity.MqttForwardRule;
import site.bleem.wechat.modules.mqtt.entity.MqttSubscription;
import site.bleem.wechat.modules.mqtt.service.MqttForwardService;
import site.bleem.wechat.modules.wx.dao.WxUserMapper;
import site.bleem.wechat.modules.wx.entity.WxMsg;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.modules.wx.service.WxMsgService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 见 {@link MqttForwardService}。
 *
 * 48 小时客服消息窗口：发不出去（微信返回 40003/43004 等）只记日志，
 * 不重试、不预检，已与用户确认接受这个限制。
 *
 * 配置类错误（IP 白名单、密钥、接口授权）是另一回事：它不会自愈，
 * 混在窗口过期的 WARN 里会被当成噪音忽略，所以单独提到 ERROR。
 */
@Slf4j
@Service
public class MqttForwardServiceImpl implements MqttForwardService {

    /**
     * 微信配置类错误码：IP 不在白名单（40164，部署换机器最常见）、
     * AppSecret 无效（40125）、access_token 无效（40001）、接口未授权（48001）。
     * 这些都要人改配置才能好，不会自愈。
     */
    private static final List<Integer> CONFIG_ERR_CODES =
            Arrays.asList(40164, 40125, 40001, 48001);

    /** WxErrorException 被上层包一层时，从 message 里取错误码（WxJava 格式：「错误代码：40164, ...」） */
    private static final Pattern ERR_CODE_PATTERN = Pattern.compile("错误代码：(\\d+)");

    private final MqttSubscriptionMapper subscriptionMapper;
    private final MqttForwardRuleMapper forwardRuleMapper;
    private final WxMpService wxMpService;
    private final WxMsgService wxMsgService;
    private final WxUserMapper wxUserMapper;
    private final WxAccountService wxAccountService;

    public MqttForwardServiceImpl(MqttSubscriptionMapper subscriptionMapper,
                                   MqttForwardRuleMapper forwardRuleMapper,
                                   WxMpService wxMpService,
                                   WxMsgService wxMsgService,
                                   WxUserMapper wxUserMapper,
                                   WxAccountService wxAccountService) {
        this.subscriptionMapper = subscriptionMapper;
        this.forwardRuleMapper = forwardRuleMapper;
        this.wxMpService = wxMpService;
        this.wxMsgService = wxMsgService;
        this.wxUserMapper = wxUserMapper;
        this.wxAccountService = wxAccountService;
    }

    @Override
    public List<MqttForwardStatus> onMessage(String topic, String payload) {
        List<MqttForwardStatus> result = new ArrayList<>();
        // 同一个 topic 可能被多条订阅记录（不同 appid）监听，逐条检查转发规则
        List<MqttSubscription> subs = subscriptionMapper.selectList(
                new QueryWrapper<MqttSubscription>().eq("topic", topic).eq("enabled", 1));
        for (MqttSubscription sub : subs) {
            MqttForwardRule rule = forwardRuleMapper.selectOne(
                    new QueryWrapper<MqttForwardRule>()
                            .eq("subscription_id", sub.getId())
                            .eq("enabled", 1));
            if (rule == null) continue;

            String keyword = sub.getFilterKeyword();
            if (StringUtils.hasText(keyword) && !payload.contains(keyword)) {
                continue; // 配置了关键字但没命中，不转发
            }

            forward(sub, rule, payload, result);
        }
        fillUserInfo(result);
        return result;
    }

    private void forward(MqttSubscription sub, MqttForwardRule rule, String payload,
                         List<MqttForwardStatus> result) {
        if (!MqttForwardRule.MSG_TYPE_TEXT.equals(rule.getMsgType())) {
            log.warn("[MQTT转发] 暂不支持的消息类型 {}，跳过", rule.getMsgType());
            return;
        }
        // 业务按 target_user_ids；发送时按当前公众号查出粉丝，取微信要的 openid。
        // 已不属于该公众号（或已删除）的 user_id 直接跳过
        List<WxUser> fans = targetFans(sub, rule);
        if (fans.isEmpty()) return;

        String content = buildContent(sub, payload);
        String appid = wxAccountService.appidOf(sub.getAccountId());
        try {
            wxMpService.switchoverTo(appid);
        } catch (Exception e) {
            log.error("[MQTT转发] 切换公众号失败 appid={}，放弃本次转发", appid, e);
            for (WxUser fan : fans) {
                result.add(failed(fan.getOpenid(), "切换公众号失败"));
            }
            return;
        }

        for (WxUser fan : fans) {
            String openid = fan.getOpenid();
            try {
                wxMpService.getKefuService().sendKefuMessage(
                        WxMpKefuMessage.TEXT().toUser(openid).content(content).build());
                recordSent(fan, appid, content);
                result.add(success(openid));
            } catch (Exception e) {
                logSendFailure(openid, sub, appid, e);
                result.add(failed(openid, briefReason(e)));
            }
        }
    }

    /**
     * 转发目标：优先 target_user_ids；迁移前的旧规则只有 target_openids 时退回它。
     * 都限定在订阅所属公众号下，保持配置时的顺序
     */
    private List<WxUser> targetFans(MqttSubscription sub, MqttForwardRule rule) {
        List<String> userIds = parseOpenids(rule.getTargetUserIds());
        boolean byUserId = !userIds.isEmpty();
        List<String> refs = byUserId ? userIds : parseOpenids(rule.getTargetOpenids());
        if (refs.isEmpty()) return Collections.emptyList();
        Map<String, WxUser> byRef = new HashMap<>();
        for (WxUser u : wxUserMapper.selectList(new QueryWrapper<WxUser>()
                .eq("account_id", sub.getAccountId()).in(byUserId ? "user_id" : "openid", refs))) {
            byRef.put(byUserId ? u.getUserId() : u.getOpenid(), u);
        }
        List<WxUser> fans = new ArrayList<>(refs.size());
        for (String ref : refs) {
            WxUser fan = byRef.get(ref);
            if (fan == null) {
                log.warn("[MQTT转发] 转发目标不在该公众号下，跳过 ref={} subscription={}", ref, sub.getId());
            } else {
                fans.add(fan);
            }
        }
        return fans;
    }

    private static MqttForwardStatus success(String openid) {
        MqttForwardStatus s = new MqttForwardStatus();
        s.setOpenid(openid);
        s.setStatus(MqttForwardStatus.SUCCESS);
        return s;
    }

    private static MqttForwardStatus failed(String openid, String error) {
        MqttForwardStatus s = new MqttForwardStatus();
        s.setOpenid(openid);
        s.setStatus(MqttForwardStatus.FAILED);
        s.setError(error);
        return s;
    }

    /** 失败原因只取一行，errmsg 里有换行会把前端的 tooltip 撑乱 */
    private static String briefReason(Exception e) {
        String message = e.getMessage();
        if (!StringUtils.hasText(message)) return "未知错误";
        int nl = message.indexOf('\n');
        return nl > 0 ? message.substring(0, nl) : message;
    }

    /** 补上昵称/备注/手机号，前端 tooltip 要显示"用户信息"而不只是 openid */
    private void fillUserInfo(List<MqttForwardStatus> statuses) {
        if (statuses.isEmpty()) return;
        List<String> openids = new ArrayList<>(statuses.size());
        for (MqttForwardStatus s : statuses) {
            openids.add(s.getOpenid());
        }
        try {
            // 主键已是 user_id，不能用 selectBatchIds(openids)
            List<WxUser> users = wxUserMapper.selectList(
                    new QueryWrapper<WxUser>().in("openid", openids));
            Map<String, WxUser> byOpenid = new HashMap<>(users.size());
            for (WxUser u : users) {
                byOpenid.put(u.getOpenid(), u);
            }
            for (MqttForwardStatus s : statuses) {
                WxUser u = byOpenid.get(s.getOpenid());
                s.setName(displayName(s.getOpenid(), u));
                if (u != null) {
                    s.setUserId(u.getUserId());
                    s.setPhone(u.getPhone());
                }
            }
        } catch (Exception e) {
            // 查不到粉丝资料不影响状态点本身，退化成只显示 openid
            log.warn("[MQTT转发] 查询粉丝资料失败：{}", e.getMessage());
            for (MqttForwardStatus s : statuses) {
                if (s.getName() == null) s.setName(s.getOpenid());
            }
        }
    }

    /** 备注 > 昵称 > openid，和工况台粉丝列表的口径一致 */
    private static String displayName(String openid, WxUser user) {
        if (user == null) return openid;
        if (StringUtils.hasText(user.getRemark())) return user.getRemark();
        if (StringUtils.hasText(user.getNickname())) return user.getNickname();
        return openid;
    }

    /**
     * 转发成功的消息也要进 wx_msg：它同样占用微信每轮 5 条的客服消息额度，
     * 会话收尾提醒是按 wx_msg 里本轮出站条数计数的，漏记就会多发一条必然失败的提醒。
     * <p>
     * 显式带上 appid，不依赖 WxMpConfigStorageHolder——那是线程本地变量。
     */
    private void recordSent(WxUser fan, String appid, String content) {
        try {
            WxMsg msg = WxMsg.buildOutMsg(WxConsts.KefuMsgType.TEXT, fan.getOpenid(),
                    new JSONObject().fluentPut("content", content));
            msg.setAppid(appid);
            msg.setAccountId(fan.getAccountId());
            msg.setUserId(fan.getUserId());
            wxMsgService.addWxMsg(msg);
        } catch (Exception e) {
            log.warn("[MQTT转发] 消息已发出但记录失败 userId={} appid={}", fan.getUserId(), appid, e);
        }
    }

    /**
     * 配置类错误记 ERROR（需人工处理），其余按 WARN 处理。
     * WARN 里绝大多数是 48 小时客服消息窗口已过期，按约定不重试、只记日志。
     */
    private void logSendFailure(String openid, MqttSubscription sub, String appid, Exception e) {
        if (CONFIG_ERR_CODES.contains(extractErrCode(e))) {
            log.error("[MQTT转发] 发送客服消息失败（配置错误，需人工检查公众号 IP 白名单/密钥）"
                    + " openid={} appid={} topic={}：{}", openid, appid, sub.getTopic(), e.getMessage());
        } else {
            log.warn("[MQTT转发] 发送客服消息失败 openid={} appid={} topic={}：{}",
                    openid, appid, sub.getTopic(), e.getMessage());
        }
    }

    /** 取不到错误码返回 -1，按普通失败记 WARN */
    private static int extractErrCode(Exception e) {
        if (e instanceof WxErrorException) {
            return ((WxErrorException) e).getError().getErrorCode();
        }
        String message = e.getMessage();
        if (!StringUtils.hasText(message)) return -1;
        Matcher matcher = ERR_CODE_PATTERN.matcher(message);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : -1;
    }

    /** 转发内容：别名/topic 作标题，payload 原文作正文，和部署通知同风格 */
    private String buildContent(MqttSubscription sub, String payload) {
        String title = StringUtils.hasText(sub.getAlias()) ? sub.getAlias() : sub.getTopic();
        return "📨 " + title + "\n" + payload;
    }

    private List<String> parseOpenids(String json) {
        if (!StringUtils.hasText(json)) return Collections.emptyList();
        try {
            JSONArray arr = JSONArray.parseArray(json);
            List<String> result = new ArrayList<>(arr.size());
            for (int i = 0; i < arr.size(); i++) {
                String s = arr.getString(i);
                if (StringUtils.hasText(s)) result.add(s);
            }
            return result;
        } catch (Exception e) {
            log.error("[MQTT转发] 转发目标解析失败: {}", json, e);
            return Collections.emptyList();
        }
    }
}
