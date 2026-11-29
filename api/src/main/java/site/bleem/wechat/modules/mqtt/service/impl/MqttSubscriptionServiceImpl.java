package site.bleem.wechat.modules.mqtt.service.impl;

import com.alibaba.fastjson.JSONArray;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import site.bleem.wechat.common.exception.RRException;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.Query;
import site.bleem.wechat.modules.mqtt.dao.MqttForwardRuleMapper;
import site.bleem.wechat.modules.mqtt.dao.MqttSubscriptionMapper;
import site.bleem.wechat.modules.mqtt.entity.MqttForwardRule;
import site.bleem.wechat.modules.mqtt.entity.MqttSubscription;
import site.bleem.wechat.modules.mqtt.service.MqttConnectionService;
import site.bleem.wechat.modules.mqtt.service.MqttSubscriptionService;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.service.WxUserService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class MqttSubscriptionServiceImpl extends ServiceImpl<MqttSubscriptionMapper, MqttSubscription>
        implements MqttSubscriptionService {

    private static final Logger logger = LoggerFactory.getLogger(MqttSubscriptionServiceImpl.class);

    private final MqttForwardRuleMapper forwardRuleMapper;
    private final MqttConnectionService connectionService;
    private final WxUserService wxUserService;

    public MqttSubscriptionServiceImpl(MqttForwardRuleMapper forwardRuleMapper,
                                        MqttConnectionService connectionService,
                                        WxUserService wxUserService) {
        this.forwardRuleMapper = forwardRuleMapper;
        this.connectionService = connectionService;
        this.wxUserService = wxUserService;
    }

    @Override
    public PageUtils queryPage(Map<String, Object> params) {
        String appid = (String) params.get("appid");
        String topic = (String) params.get("topic");
        Object enabledParam = params.get("enabled");

        QueryWrapper<MqttSubscription> wrapper = new QueryWrapper<MqttSubscription>()
                .eq(StringUtils.hasText(appid), "appid", appid)
                .like(StringUtils.hasText(topic), "topic", topic);
        if (enabledParam != null && StringUtils.hasText(String.valueOf(enabledParam))) {
            wrapper.eq("enabled", Integer.valueOf(String.valueOf(enabledParam)));
        }

        com.baomidou.mybatisplus.core.metadata.IPage<MqttSubscription> page =
                this.page(new Query<MqttSubscription>().getPage(params, "id", false), wrapper);
        PageUtils result = new PageUtils(page);
        result.setList(attachForwardSummary(page.getRecords()));
        return result;
    }

    /** 每行拼上「是否配了转发、目标用户数」，列表页用来打标签 */
    private List<Map<String, Object>> attachForwardSummary(List<MqttSubscription> rows) {
        List<Map<String, Object>> list = new ArrayList<>(rows.size());
        if (rows.isEmpty()) return list;

        List<Long> ids = new ArrayList<>(rows.size());
        for (MqttSubscription r : rows) ids.add(r.getId());
        Map<Long, MqttForwardRule> ruleBySubId = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            forwardRuleMapper.selectList(new QueryWrapper<MqttForwardRule>().in("subscription_id", ids))
                    .forEach(r -> ruleBySubId.put(r.getSubscriptionId(), r));
        }

        for (MqttSubscription r : rows) {
            Map<String, Object> m = new LinkedHashMap<>(12);
            m.put("id", r.getId());
            m.put("appid", r.getAppid());
            m.put("topic", r.getTopic());
            m.put("qos", r.getQos());
            m.put("alias", r.getAlias());
            m.put("subscriptionId", r.getSubscriptionId());
            m.put("userProperties", r.getUserProperties());
            m.put("filterKeyword", r.getFilterKeyword());
            m.put("enabled", r.getEnabled());
            m.put("createTime", r.getCreateTime());

            MqttForwardRule rule = ruleBySubId.get(r.getId());
            boolean forwardEnabled = rule != null && Integer.valueOf(1).equals(rule.getEnabled());
            m.put("forwardEnabled", forwardEnabled);
            m.put("forwardTargetCount", rule == null ? 0 : parseOpenidsCount(rule.getTargetOpenids()));
            list.add(m);
        }
        return list;
    }

    private int parseOpenidsCount(String json) {
        if (!StringUtils.hasText(json)) return 0;
        try {
            return JSONArray.parseArray(json).size();
        } catch (Exception e) {
            return 0;
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void create(MqttSubscription subscription, ForwardConfig forward) {
        if (!StringUtils.hasText(subscription.getAppid()) || !StringUtils.hasText(subscription.getTopic())) {
            throw new RRException("appid 与 topic 不能为空");
        }
        this.save(subscription);
        saveForward(subscription.getId(), forward);

        if (Integer.valueOf(1).equals(subscription.getEnabled())) {
            connectionService.subscribe(subscription);
        }
        logger.info("[MQTT订阅] 新增 topic={} appid={}", subscription.getTopic(), subscription.getAppid());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void update(MqttSubscription subscription, ForwardConfig forward) {
        if (subscription.getId() == null) {
            throw new RRException("id 不能为空");
        }
        MqttSubscription existing = this.getById(subscription.getId());
        if (existing == null) {
            throw new RRException("订阅不存在");
        }

        boolean topicChanged = !existing.getTopic().equals(subscription.getTopic());
        boolean wasEnabled = Integer.valueOf(1).equals(existing.getEnabled());
        boolean willEnabled = subscription.getEnabled() == null
                ? wasEnabled : Integer.valueOf(1).equals(subscription.getEnabled());

        this.updateById(subscription);
        saveForward(subscription.getId(), forward);

        // topic 变了：旧的一定要退订（不管新状态是否启用）
        if (topicChanged && wasEnabled) {
            connectionService.unsubscribe(existing.getTopic());
        }
        if (willEnabled && (topicChanged || !wasEnabled)) {
            MqttSubscription fresh = this.getById(subscription.getId());
            connectionService.subscribe(fresh);
        } else if (!willEnabled && wasEnabled) {
            connectionService.unsubscribe(existing.getTopic());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        MqttSubscription existing = this.getById(id);
        if (existing == null) return;
        if (Integer.valueOf(1).equals(existing.getEnabled())) {
            connectionService.unsubscribe(existing.getTopic());
        }
        // mqtt_forward_rule 有外键 ON DELETE CASCADE，不用手动删
        this.removeById(id);
    }

    @Override
    public ForwardConfig getForward(Long subscriptionId) {
        MqttForwardRule rule = forwardRuleMapper.selectOne(
                new QueryWrapper<MqttForwardRule>().eq("subscription_id", subscriptionId));
        if (rule == null) return null;
        ForwardConfig cfg = new ForwardConfig();
        cfg.enabled = Integer.valueOf(1).equals(rule.getEnabled());
        cfg.msgType = rule.getMsgType();
        cfg.targetOpenids = new ArrayList<>();
        try {
            JSONArray arr = JSONArray.parseArray(rule.getTargetOpenids());
            for (int i = 0; i < arr.size(); i++) cfg.targetOpenids.add(arr.getString(i));
        } catch (Exception ignored) {
        }
        return cfg;
    }

    private void saveForward(Long subscriptionId, ForwardConfig forward) {
        MqttForwardRule existing = forwardRuleMapper.selectOne(
                new QueryWrapper<MqttForwardRule>().eq("subscription_id", subscriptionId));

        if (forward == null) {
            // 不配转发：如果之前配过，删掉
            if (existing != null) forwardRuleMapper.deleteById(existing.getId());
            return;
        }

        MqttForwardRule rule = existing == null ? new MqttForwardRule() : existing;
        rule.setSubscriptionId(subscriptionId);
        rule.setMsgType(StringUtils.hasText(forward.msgType) ? forward.msgType : MqttForwardRule.MSG_TYPE_TEXT);
        rule.setTargetOpenids(JSONArray.toJSONString(
                forward.targetOpenids == null ? new ArrayList<>() : forward.targetOpenids));
        rule.setEnabled(forward.enabled ? 1 : 0);

        if (existing == null) {
            forwardRuleMapper.insert(rule);
        } else {
            forwardRuleMapper.updateById(rule);
        }
    }

    @Override
    public List<Map<String, Object>> searchFans(String appid, String keyword) {
        QueryWrapper<WxUser> w = new QueryWrapper<WxUser>()
                .eq(StringUtils.hasText(appid), "appid", appid)
                .eq("subscribe", 1);
        if (StringUtils.hasText(keyword)) {
            w.and(q -> q.like("openid", keyword)
                    .or().like("nickname", keyword)
                    .or().like("phone", keyword));
        }
        w.orderByDesc("subscribe_time").last("limit 50");

        List<Map<String, Object>> list = new ArrayList<>();
        for (WxUser u : wxUserService.list(w)) {
            Map<String, Object> m = new LinkedHashMap<>(4);
            m.put("openid", u.getOpenid());
            m.put("nickname", u.getNickname());
            m.put("phone", u.getPhone());
            list.add(m);
        }
        return list;
    }
}
