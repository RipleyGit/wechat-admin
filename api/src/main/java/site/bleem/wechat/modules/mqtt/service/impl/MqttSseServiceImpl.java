package site.bleem.wechat.modules.mqtt.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import site.bleem.wechat.modules.mqtt.dto.MqttForwardStatus;
import site.bleem.wechat.modules.mqtt.service.MqttSseService;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 见 {@link MqttSseService}。
 *
 * 一次性 ticket 存 Redis（30 秒过期），SSE 连接本身存内存（单实例够用，
 * 这个页面不是多实例高可用场景）。消息环固定 100 条，超出丢最旧的。
 */
@Slf4j
@Service
public class MqttSseServiceImpl implements MqttSseService {

    private static final String TICKET_KEY = "wx:mqtt:sse:ticket:";
    private static final int MAX_RECENT = 100;
    /** SSE 连接长时间没有事件会被某些代理判定为超时断开，定时发心跳保活 */
    private static final long SSE_TIMEOUT_MS = 0L; // 0 = 不超时，由客户端/代理决定

    private final RedisTemplate<String, Object> redisTemplate;
    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
    private final Deque<Map<String, Object>> recent = new ArrayDeque<>(MAX_RECENT);

    public MqttSseServiceImpl(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public String issueTicket() {
        String ticket = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(TICKET_KEY + ticket, "1", Duration.ofSeconds(30));
        return ticket;
    }

    @Override
    public boolean consumeTicket(String ticket) {
        if (!StringUtils.hasText(ticket)) return false;
        Boolean deleted = redisTemplate.delete(TICKET_KEY + ticket);
        return Boolean.TRUE.equals(deleted);
    }

    @Override
    public SseEmitter register() {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emitters.add(emitter);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(e -> emitters.remove(emitter));

        // 补发内存里的历史消息，让刚打开页面不至于空白
        try {
            for (Map<String, Object> m : recent()) {
                emitter.send(SseEmitter.event().name("message").data(m));
            }
        } catch (Exception e) {
            log.warn("[MQTT-SSE] 补发历史消息失败", e);
        }
        return emitter;
    }

    @Override
    public synchronized void broadcast(String direction, String topic, int qos, String msgId, String payload) {
        Map<String, Object> m = new LinkedHashMap<>(6);
        m.put("direction", direction);
        m.put("topic", topic);
        m.put("qos", qos);
        m.put("msgId", msgId);
        m.put("payload", payload);
        m.put("time", new Date());

        if (recent.size() >= MAX_RECENT) recent.pollFirst();
        recent.addLast(m);

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("message").data(m));
            } catch (Exception e) {
                // 连接已失效，移除；客户端会自动重连（EventSource 原生支持）
                emitters.remove(emitter);
            }
        }
    }

    @Override
    public synchronized void broadcastForwardStatus(String msgId, List<MqttForwardStatus> statuses) {
        if (!StringUtils.hasText(msgId)) return;
        // 同时写回内存环：页面刷新后补发的历史消息也要带状态点
        for (Map<String, Object> m : recent) {
            if (msgId.equals(m.get("msgId"))) {
                m.put("forwardStatus", statuses);
                break;
            }
        }

        Map<String, Object> event = new LinkedHashMap<>(2);
        event.put("msgId", msgId);
        event.put("statuses", statuses);
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("forward-status").data(event));
            } catch (Exception e) {
                emitters.remove(emitter);
            }
        }
    }

    @Override
    public List<Map<String, Object>> recent() {
        synchronized (this) {
            return new ArrayList<>(Collections.unmodifiableCollection(recent));
        }
    }
}
