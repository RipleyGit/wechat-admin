package site.bleem.wechat.modules.mqtt.manage;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import site.bleem.wechat.common.exception.RRException;
import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.mqtt.entity.MqttSubscription;
import site.bleem.wechat.modules.mqtt.service.MqttConnectionService;
import site.bleem.wechat.modules.mqtt.service.MqttSubscriptionService;

import java.nio.charset.StandardCharsets;

/**
 * 发布消息到 broker。方案见 .docs/mqtt-message-queue.md §7。
 *
 * topic 只能是已有订阅列表里的（前端下拉选），这里再校验一次，
 * 不接受任意 topic——避免误发到不受控的主题。
 *
 * 发布出去的这条消息会由 broker 回推给订阅端（direction=out 的气泡），
 * 转发到微信的结果则在回推的 in 消息上，经 SSE 的 forward-status 事件送达，
 * 所以这个接口只负责发，不返回转发状态。
 */
@RestController
@RequestMapping("/manage/mqtt")
@Api(tags = {"MQTT 消息队列-发布"})
public class MqttPublishManageController {

    private final MqttSubscriptionService subscriptionService;
    private final MqttConnectionService connectionService;

    public MqttPublishManageController(MqttSubscriptionService subscriptionService,
                                        MqttConnectionService connectionService) {
        this.subscriptionService = subscriptionService;
        this.connectionService = connectionService;
    }

    @PostMapping("/publish")
    @RequiresPermissions("wx:mqtt:publish")
    @ApiOperation(value = "发布消息")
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
        return R.ok();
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
