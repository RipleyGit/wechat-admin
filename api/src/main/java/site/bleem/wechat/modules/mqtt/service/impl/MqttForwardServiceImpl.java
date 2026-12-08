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
import site.bleem.wechat.modules.mqtt.entity.MqttForwardRule;
import site.bleem.wechat.modules.mqtt.entity.MqttSubscription;
import site.bleem.wechat.modules.mqtt.service.MqttForwardService;
import site.bleem.wechat.modules.wx.entity.WxMsg;
import site.bleem.wechat.modules.wx.service.WxMsgService;

import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.UUID;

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
    private final StringRedisTemplate redisTemplate;

    public MqttForwardServiceImpl(MqttSubscriptionMapper subscriptionMapper,
                                   MqttForwardRuleMapper forwardRuleMapper,
                                   WxMpService wxMpService,
                                   WxMsgService wxMsgService,
                                   StringRedisTemplate redisTemplate) {
        this.subscriptionMapper = subscriptionMapper;
        this.forwardRuleMapper = forwardRuleMapper;
        this.wxMpService = wxMpService;
        this.wxMsgService = wxMsgService;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void onMessage(String topic, String payload) {
        String msgId = generateMsgId();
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

            forward(sub, rule, payload, msgId);
        }
    }

    private static String generateMsgId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private void forward(MqttSubscription sub, MqttForwardRule rule, String payload, String msgId) {
        if (!MqttForwardRule.MSG_TYPE_TEXT.equals(rule.getMsgType())) {
            log.warn("[MQTT转发] 暂不支持的消息类型 {}，跳过", rule.getMsgType());
            return;
        }
        List<String> openids = parseOpenids(rule.getTargetOpenids());
        if (openids.isEmpty()) return;

        String content = buildContent(sub, payload);
        try {
            wxMpService.switchoverTo(sub.getAppid());
        } catch (Exception e) {
            log.error("[MQTT转发] 切换公众号失败 appid={}，放弃本次转发", sub.getAppid(), e);
            return;
        }

        for (String openid : openids) {
            try {
                wxMpService.getKefuService().sendKefuMessage(
                        WxMpKefuMessage.TEXT().toUser(openid).content(content).build());
                recordSent(sub.getAppid(), openid, content);
                recordStatus(msgId, openid, 1); // 1 = success
            } catch (Exception e) {
                logSendFailure(openid, sub, e);
                recordStatus(msgId, openid, 0); // 0 = failed
            }
        }
    }

    /** 记录单条消息的转发状态：{msgId}:{openid} = success|failed，10 分钟过期 */
    private void recordStatus(String msgId, String openid, int status) {
        String key = "mqtt:forward:" + msgId + ":" + openid;
        String value = status == 1 ? "success" : "failed";
        redisTemplate.opsForValue().set(key, value, Duration.ofMinutes(10));
    }

    /**
     * 转发成功的消息也要进 wx_msg：它同样占用微信每轮 5 条的客服消息额度，
     * 会话收尾提醒是按 wx_msg 里本轮出站条数计数的，漏记就会多发一条必然失败的提醒。
     * <p>
     * 显式带上 appid，不依赖 WxMpConfigStorageHolder——那是线程本地变量。
     */
    private void recordSent(String appid, String openid, String content) {
        try {
            WxMsg msg = WxMsg.buildOutMsg(WxConsts.KefuMsgType.TEXT, openid,
                    new JSONObject().fluentPut("content", content));
            msg.setAppid(appid);
            wxMsgService.addWxMsg(msg);
        } catch (Exception e) {
            log.warn("[MQTT转发] 消息已发出但记录失败 openid={} appid={}", openid, appid, e);
        }
    }

    /**
     * 配置类错误记 ERROR（需人工处理），其余按 WARN 处理。
     * WARN 里绝大多数是 48 小时客服消息窗口已过期，按约定不重试、只记日志。
     */
    private void logSendFailure(String openid, MqttSubscription sub, Exception e) {
        if (CONFIG_ERR_CODES.contains(extractErrCode(e))) {
            log.error("[MQTT转发] 发送客服消息失败（配置错误，需人工检查公众号 IP 白名单/密钥）"
                    + " openid={} appid={} topic={}：{}", openid, sub.getAppid(), sub.getTopic(), e.getMessage());
        } else {
            log.warn("[MQTT转发] 发送客服消息失败 openid={} appid={} topic={}：{}",
                    openid, sub.getAppid(), sub.getTopic(), e.getMessage());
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
        if (!StringUtils.hasText(json)) return java.util.Collections.emptyList();
        try {
            JSONArray arr = JSONArray.parseArray(json);
            List<String> result = new java.util.ArrayList<>(arr.size());
            for (int i = 0; i < arr.size(); i++) {
                String s = arr.getString(i);
                if (StringUtils.hasText(s)) result.add(s);
            }
            return result;
        } catch (Exception e) {
            log.error("[MQTT转发] target_openids 解析失败: {}", json, e);
            return java.util.Collections.emptyList();
        }
    }
}
