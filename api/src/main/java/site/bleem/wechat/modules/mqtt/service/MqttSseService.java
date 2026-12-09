package site.bleem.wechat.modules.mqtt.service;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import site.bleem.wechat.modules.mqtt.dto.MqttForwardStatus;

import java.util.List;
import java.util.Map;

/**
 * MQTT 消息的 SSE 推送与一次性 ticket。方案见 .docs/mqtt-message-queue.md §8。
 *
 * 消息不落库，只在内存保留最近 N 条，供新建立的 SSE 连接补发（避免刚打开页面
 * 空白到下一条消息才有内容）。
 */
public interface MqttSseService {

    /** 签发一次性 ticket（30 秒有效），供 /mqtt/sse?ticket= 校验身份 */
    String issueTicket();

    /** 校验并消费 ticket，一次性 */
    boolean consumeTicket(String ticket);

    /** 注册一个 SSE 连接，返回时先补发内存里的历史消息 */
    SseEmitter register();

    /**
     * 广播一条消息给所有在线连接，并存入内存环。
     *
     * @param direction "in"（收到）或 "out"（发出）
     * @param msgId     消息 ID，前端用它和后续的转发状态对上；没有就传 null
     */
    void broadcast(String direction, String topic, int qos, String msgId, String payload);

    /**
     * 广播一条消息的逐用户转发结果。前端把它挂到同 msgId 的气泡上，
     * 显示每人一个状态点（绿=成功、红=失败）。
     */
    void broadcastForwardStatus(String msgId, List<MqttForwardStatus> statuses);

    /** 内存里最近的消息，供新连接补发 */
    List<Map<String, Object>> recent();
}
