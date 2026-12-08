package site.bleem.wechat.modules.mqtt.manage;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.Data;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import site.bleem.wechat.common.exception.RRException;
import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.mqtt.entity.MqttSubscription;
import site.bleem.wechat.modules.mqtt.service.MqttConnectionService;
import site.bleem.wechat.modules.mqtt.service.MqttSubscriptionService;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 发布消息到 broker。方案见 .docs/mqtt-message-queue.md §7。
 *
 * topic 只能是已有订阅列表里的（前端下拉选），这里再校验一次，
 * 不接受任意 topic——避免误发到不受控的主题。
 */
@RestController
@RequestMapping("/manage/mqtt")
@Api(tags = {"MQTT 消息队列-发布"})
public class MqttPublishManageController {

    private final MqttSubscriptionService subscriptionService;
    private final MqttConnectionService connectionService;
    private final StringRedisTemplate redisTemplate;

    public MqttPublishManageController(MqttSubscriptionService subscriptionService,
                                        MqttConnectionService connectionService,
                                        StringRedisTemplate redisTemplate) {
        this.subscriptionService = subscriptionService;
        this.connectionService = connectionService;
        this.redisTemplate = redisTemplate;
    }

    @PostMapping("/publish")
    @RequiresPermissions("wx:mqtt:publish")
    @ApiOperation(value = "发布消息（返回 msgId 用于查询转发状态）")
    public R publish(@RequestBody PublishForm form) {
        if (!StringUtils.hasText(form.getTopic()) || form.getPayload() == null) {
            throw new RRException("topic 与 payload 不能为空");
        }
        boolean topicExists = subscriptionService.count(
                new QueryWrapper<MqttSubscription>().eq("topic", form.getTopic())) > 0;
        if (!topicExists) {
            throw new RRException("topic 不在已有订阅列表中，请先添加订阅");
        }
        int qos = form.getQos() == null ? 0 : form.getQos();
        try {
            connectionService.publish(form.getTopic(), form.getPayload().getBytes(StandardCharsets.UTF_8),
                    qos, Boolean.TRUE.equals(form.getRetain()));
        } catch (Exception e) {
            throw new RRException("发布失败：" + e.getMessage());
        }
        // 生成一个短 ID，前端用这个 ID 轮询查询各用户的转发状态
        String msgId = generateMsgId();
        return R.ok().put("msgId", msgId);
    }

    private static String generateMsgId() {
        return java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    @GetMapping("/forwardStatus/{msgId}")
    @RequiresPermissions("wx:mqtt:publish")
    @ApiOperation(value = "查询消息转发状态")
    public R forwardStatus(@PathVariable String msgId) {
        Map<String, String> status = new HashMap<>();
        // 扫 Redis 里该 msgId 下所有用户的转发结果
        // Pattern: mqtt:forward:{msgId}:*
        redisTemplate.keys("mqtt:forward:" + msgId + ":*").forEach(key -> {
            String value = redisTemplate.opsForValue().get(key);
            int lastColon = key.lastIndexOf(':');
            if (lastColon > 0) {
                String openid = key.substring(lastColon + 1);
                status.put(openid, value);
            }
        });
        return R.ok().put(status);
    }

    public static class PublishForm {
        private String topic;
        private String payload;
        private Integer qos;
        private Boolean retain;

        public String getTopic() { return topic; }
        public void setTopic(String topic) { this.topic = topic; }
        public String getPayload() { return payload; }
        public void setPayload(String payload) { this.payload = payload; }
        public Integer getQos() { return qos; }
        public void setQos(Integer qos) { this.qos = qos; }
        public Boolean getRetain() { return retain; }
        public void setRetain(Boolean retain) { this.retain = retain; }
    }
}
