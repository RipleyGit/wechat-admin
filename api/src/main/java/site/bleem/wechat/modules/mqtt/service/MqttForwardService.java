package site.bleem.wechat.modules.mqtt.service;

/**
 * 按订阅的转发规则，把收到的 MQTT 消息封装成微信文本客服消息推给目标粉丝。
 * 方案见 .docs/mqtt-message-queue.md §6。
 *
 * 48 小时客服消息窗口限制：发不出去只记日志，不重试、不预检（已确认接受）。
 */
public interface MqttForwardService {

    /**
     * 收到消息后调用。内部按 topic 查有效订阅与启用的转发规则，
     * filter_keyword 命中（或未配置）才转发；没有命中规则直接返回。
     */
    void onMessage(String topic, String payload);
}
