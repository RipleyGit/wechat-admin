package site.bleem.wechat.modules.wx.service;

import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import site.bleem.wechat.config.TaskExcutor;
import site.bleem.wechat.modules.mqtt.service.MqttConnectionService;
import site.bleem.wechat.modules.wx.entity.WxUser;

import java.nio.charset.StandardCharsets;

/**
 * 把公众号粉丝事件发布到 MQTT，供各业务系统订阅处理（不再按系统配置 HTTP 转发规则）。
 *
 * <h3>wx-account/unsubscribe：粉丝取消关注</h3>
 * QoS 1、不保留。消息体（JSON）：
 * <pre>
 * {
 *   "event": "unsubscribe",
 *   "msgId": "&lt;openid&gt;:&lt;eventTime&gt;",   // 去重键，同一次取关微信重推时不变
 *   "userId": "3f9a1c0e7b2d4a6c8e",          // wx_user.user_id，库里没有该粉丝时为 null
 *   "openid": "o6_bmjrPTlm6_2sgVt7hMZOPfL2M",
 *   "appid": "wx...",
 *   "accountId": "...",                      // wx_account.account_id
 *   "eventTime": 1798000000                   // 微信事件时间（秒）
 * }
 * </pre>
 * 业务系统以 userId 识别用户（与扫码回调、门户授权码一致）。
 *
 * 投递语义是「尽力而为」：发布在后台线程执行，不阻塞给微信的 5 秒应答；
 * MQTT 未连接或发布失败只记日志，不重试、不落库。订阅方需按 msgId 幂等。
 */
@Slf4j
@Service
public class WxAccountEventPublisher {

    public static final String TOPIC_UNSUBSCRIBE = "wx-account/unsubscribe";
    private static final int QOS = 1;

    private final MqttConnectionService mqttConnectionService;
    private final WxUserService wxUserService;
    private final WxAccountService wxAccountService;

    public WxAccountEventPublisher(MqttConnectionService mqttConnectionService,
                                   WxUserService wxUserService,
                                   WxAccountService wxAccountService) {
        this.mqttConnectionService = mqttConnectionService;
        this.wxUserService = wxUserService;
        this.wxAccountService = wxAccountService;
    }

    /**
     * 异步发布取消关注事件。appid 必须由调用方在微信消息线程里取好（WxMpConfigStorageHolder 是线程变量）。
     */
    public void publishUnsubscribe(String appid, String openid, Long eventTime) {
        if (!StringUtils.hasText(openid)) {
            return;
        }
        long time = eventTime != null ? eventTime : System.currentTimeMillis() / 1000;
        TaskExcutor.submit(() -> doPublishUnsubscribe(appid, openid, time));
    }

    private void doPublishUnsubscribe(String appid, String openid, long eventTime) {
        try {
            String accountId = StringUtils.hasText(appid) ? wxAccountService.accountIdOf(appid) : null;
            WxUser user = findUser(accountId, openid);

            JSONObject body = new JSONObject(true);
            body.put("event", "unsubscribe");
            body.put("msgId", openid + ":" + eventTime);
            body.put("userId", user != null ? user.getUserId() : null);
            body.put("openid", openid);
            body.put("appid", appid);
            body.put("accountId", accountId);
            body.put("eventTime", eventTime);

            if (!mqttConnectionService.isConnected()) {
                log.warn("[WX_EVENT_MQ] MQTT 未连接，丢弃取消关注事件 openid={}", openid);
                return;
            }
            mqttConnectionService.publish(TOPIC_UNSUBSCRIBE,
                body.toJSONString().getBytes(StandardCharsets.UTF_8), QOS, false);
            log.info("[WX_EVENT_MQ] 已发布取消关注事件 topic={} openid={} userId={}",
                TOPIC_UNSUBSCRIBE, openid, body.get("userId"));
        } catch (Exception e) {
            log.error("[WX_EVENT_MQ] 发布取消关注事件失败 openid={}", openid, e);
        }
    }

    private WxUser findUser(String accountId, String openid) {
        QueryWrapper<WxUser> query = new QueryWrapper<WxUser>()
            .select("user_id")
            .eq("openid", openid)
            .eq(StringUtils.hasText(accountId), "account_id", accountId)
            .last("limit 1");
        return wxUserService.getOne(query, false);
    }
}
