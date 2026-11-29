package site.bleem.wechat.modules.mqtt.service;

import site.bleem.wechat.modules.mqtt.entity.MqttSubscription;

/**
 * MQTT 长连接管理：建连、按库里配置批量订阅、动态增删订阅、发布消息。
 * 方案见 .docs/mqtt-message-queue.md。
 */
public interface MqttConnectionService {

    /** 当前是否已连上 broker */
    boolean isConnected();

    /** 动态订阅一个 topic（新增/启用订阅时调用）。连接未就绪时静默跳过，等重连后统一恢复 */
    void subscribe(MqttSubscription subscription);

    /** 取消订阅（删除/停用订阅时调用） */
    void unsubscribe(String topic);

    /**
     * 发布一条消息到 broker。
     *
     * @param topic   必须是已存在的订阅（由调用方校验），不在这里做业务校验
     * @param payload 原始字节
     * @param qos     0/1/2
     * @param retain  是否保留消息
     */
    void publish(String topic, byte[] payload, int qos, boolean retain) throws Exception;
}
