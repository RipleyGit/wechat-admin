package site.bleem.wechat.modules.mqtt.manage;

import site.bleem.wechat.common.annotation.CurrentAccountId;
import com.alibaba.fastjson.JSONObject;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.*;
import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.mqtt.entity.MqttSubscription;
import site.bleem.wechat.modules.mqtt.service.MqttSseService;
import site.bleem.wechat.modules.mqtt.service.MqttSubscriptionService;

import java.util.Map;

/**
 * MQTT 订阅管理-管理后台。方案见 .docs/mqtt-message-queue.md。
 *
 * 入参里的 forward 是可选的转发配置（{enabled, msgType, targetUserIds}），
 * 不传表示这条订阅不配转发。
 */
@RestController
@RequestMapping("/manage/mqtt")
@Api(tags = {"MQTT 消息队列-管理后台"})
public class MqttSubscriptionManageController {

    private final MqttSubscriptionService subscriptionService;
    private final MqttSseService sseService;

    public MqttSubscriptionManageController(MqttSubscriptionService subscriptionService,
                                             MqttSseService sseService) {
        this.subscriptionService = subscriptionService;
        this.sseService = sseService;
    }

    @GetMapping("/list")
    @RequiresPermissions("wx:mqtt:list")
    @ApiOperation(value = "订阅列表")
    public R list(@CurrentAccountId String accountId, @RequestParam Map<String, Object> params) {
        params.remove("appid");
        params.put("accountId", accountId);
        return R.ok().put(subscriptionService.queryPage(params));
    }

    @GetMapping("/forward/{id}")
    @RequiresPermissions("wx:mqtt:list")
    @ApiOperation(value = "查询某订阅的转发配置")
    public R getForward(@CurrentAccountId String accountId, @PathVariable("id") Long id) {
        subscriptionService.requireOwned(accountId, id);
        return R.ok().put(subscriptionService.getForward(id));
    }

    @PostMapping("/save")
    @RequiresPermissions("wx:mqtt:save")
    @ApiOperation(value = "新增订阅")
    public R save(@CurrentAccountId String accountId, @RequestBody Request req) {
        // 订阅归属取当前工作公众号（cookie），不信任请求体里的 appid/accountId
        req.accountId = accountId;
        subscriptionService.create(req.toSubscription(), req.toForward());
        return R.ok();
    }

    @PutMapping("/update")
    @RequiresPermissions("wx:mqtt:update")
    @ApiOperation(value = "修改订阅")
    public R update(@CurrentAccountId String accountId, @RequestBody Request req) {
        subscriptionService.requireOwned(accountId, req.id);
        req.accountId = accountId;
        subscriptionService.update(req.toSubscription(), req.toForward());
        return R.ok();
    }

    @DeleteMapping("/delete")
    @RequiresPermissions("wx:mqtt:delete")
    @ApiOperation(value = "删除订阅")
    public R delete(@CurrentAccountId String accountId, @RequestBody Long[] ids) {
        for (Long id : ids) subscriptionService.requireOwned(accountId, id);
        for (Long id : ids) subscriptionService.delete(id);
        return R.ok();
    }

    /** 转发目标用户下拉：按昵称/手机号/userId/openid 搜索当前公众号的粉丝 */
    @GetMapping("/searchFans")
    @RequiresPermissions("wx:mqtt:list")
    @ApiOperation(value = "搜索可作为转发目标的粉丝")
    public R searchFans(@CurrentAccountId String accountId, @RequestParam(required = false) String keyword) {
        return R.ok().put(subscriptionService.searchFans(accountId, keyword));
    }

    /** 签发 SSE 一次性 ticket：EventSource 不支持自定义 header，见 §8 */
    @PostMapping("/sseTicket")
    @RequiresPermissions("wx:mqtt:list")
    @ApiOperation(value = "签发消息流 SSE 的一次性 ticket")
    public R sseTicket() {
        Map<String, Object> data = new java.util.HashMap<>(2);
        data.put("ticket", sseService.issueTicket());
        return R.ok().put(data);
    }

    /**
     * 请求体：订阅字段 + 可选 forward 子对象。
     * 不用实体直接接收，是因为 forward 要单独拎出来传给 service。
     */
    public static class Request {
        public Long id;
        /** 由 controller 按 cookie 填，不读请求体 */
        public String accountId;
        public String topic;
        public Integer qos;
        public String alias;
        public String subscriptionId;
        public Object userProperties; // 前端传数组，这里转 JSON 字符串存库
        public String filterKeyword;
        public Integer enabled;
        public Forward forward;

        MqttSubscription toSubscription() {
            MqttSubscription s = new MqttSubscription();
            s.setId(id);
            s.setAccountId(accountId);
            s.setTopic(topic);
            if (qos != null) s.setQos(qos);
            s.setAlias(alias);
            s.setSubscriptionId(subscriptionId);
            s.setUserProperties(userProperties == null ? null : JSONObject.toJSONString(userProperties));
            s.setFilterKeyword(filterKeyword);
            if (enabled != null) s.setEnabled(enabled);
            return s;
        }

        MqttSubscriptionService.ForwardConfig toForward() {
            if (forward == null || !Boolean.TRUE.equals(forward.configured)) return null;
            MqttSubscriptionService.ForwardConfig cfg = new MqttSubscriptionService.ForwardConfig();
            cfg.enabled = forward.enabled;
            cfg.msgType = forward.msgType;
            cfg.targetUserIds = forward.targetUserIds;
            cfg.targetOpenids = forward.targetOpenids;
            return cfg;
        }
    }

    public static class Forward {
        /** 前端是否勾选了「配转发」；false/缺省时视为不配转发（toForward 返回 null） */
        public Boolean configured;
        public boolean enabled = true;
        public String msgType = "text";
        /** 转发目标粉丝的 user_id 列表（运营台口径） */
        public java.util.List<String> targetUserIds;
        /** 旧页面口径：openid 列表 */
        public java.util.List<String> targetOpenids;
    }
}
