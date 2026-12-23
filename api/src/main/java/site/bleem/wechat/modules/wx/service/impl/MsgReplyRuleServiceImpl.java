package site.bleem.wechat.modules.wx.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import site.bleem.wechat.common.exception.RRException;
import site.bleem.wechat.modules.wx.service.MsgReplyRuleService;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.Query;
import site.bleem.wechat.modules.wx.entity.MsgReplyRule;
import site.bleem.wechat.modules.wx.dao.MsgReplyRuleMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import me.chanjar.weixin.common.api.WxConsts;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class MsgReplyRuleServiceImpl extends ServiceImpl<MsgReplyRuleMapper, MsgReplyRule> implements MsgReplyRuleService {
    @Autowired
    MsgReplyRuleMapper msgReplyRuleMapper;

    @Override
    public PageUtils queryPage(Map<String, Object> params) {
        String matchValue = (String) params.get("matchValue");
        String accountId = (String) params.get("accountId");
        // 本公众号的规则 + 通用规则（account_id 为空）。原来这里 or 没包括号，
        // like 条件只挂在通用规则那一支上，按关键词搜不到本公众号的规则
        IPage<MsgReplyRule> page = this.page(
            new Query<MsgReplyRule>().getPage(params),
            new QueryWrapper<MsgReplyRule>()
                    .and(w -> w.eq(StringUtils.hasText(accountId), "account_id", accountId)
                            .or().isNull("account_id"))
                    .like(StringUtils.hasText(matchValue), "match_value", matchValue)
                    .orderByDesc("update_time")
        );

        return new PageUtils(page);
    }

    /**
     * 保存自动回复规则
     *
     * @param msgReplyRule
     */

    @Override
    public boolean save(MsgReplyRule msgReplyRule) {
        normalizeTrigger(msgReplyRule);
        // 新建时前端传 ruleId:null，Long 直接和 0 比较会拆箱 NPE
        Long ruleId = msgReplyRule.getRuleId();
        if (ruleId != null && ruleId > 0) {
            return msgReplyRuleMapper.updateById(msgReplyRule) > 0;
        }
        return msgReplyRuleMapper.insert(msgReplyRule) > 0;
    }

    /**
     * 修改走的是 IService.updateById，校验得在这里补上，否则绕过 save() 就能存进非法阈值
     */
    @Override
    public boolean updateById(MsgReplyRule entity) {
        normalizeTrigger(entity);
        return msgReplyRuleMapper.updateById(entity) > 0;
    }

    /**
     * 触发类型的默认值与校验。
     * <p>
     * 微信每轮客服消息上限是 5 条，收尾提醒至少要占 1 条，所以 threshold_count 只能 1~5：
     * 5 表示本轮已经发满 4 条时才提醒，提醒本身用掉最后 1 条额度。关掉欢迎语、业务消息
     * 直接发满 4 条的用法就靠这个值；配成 6 或更大时提醒永远发不出去，保存时就挡掉。
     */
    private static void normalizeTrigger(MsgReplyRule rule) {
        String trigger = rule.getTriggerType();
        if (!StringUtils.hasText(trigger)) {
            trigger = MsgReplyRule.TRIGGER_KEYWORD;
        }
        rule.setTriggerType(trigger);
        if (MsgReplyRule.TRIGGER_WINDOW_CLOSING.equals(trigger)) {
            int n = rule.getThresholdCount() == null ? 4 : rule.getThresholdCount();
            if (n < 1 || n > 5) {
                throw new RRException("提醒阈值只能是 1~5：微信每轮客服消息上限 5 条，提醒本身占 1 条");
            }
            rule.setThresholdCount(n);
            rule.setRemindBeforeHours(rule.getRemindBeforeHours() == null ? 6 : rule.getRemindBeforeHours());
            rule.setRecheckMinutes(rule.getRecheckMinutes() == null ? 10 : rule.getRecheckMinutes());
        }
    }

    /**
     * 获取所有的回复规则
     *
     * @return
     */
    @Override
    public List<MsgReplyRule> getRules() {
        return msgReplyRuleMapper.selectList(new QueryWrapper<MsgReplyRule>().orderByDesc("rule_id"));
    }

    /**
     * 获取当前时段内所有有效的回复规则
     *
     * @return
     */
    @Override
    public List<MsgReplyRule> getValidRules() {
        return msgReplyRuleMapper.selectList(
            new QueryWrapper<MsgReplyRule>()
                .eq("status", 1)
                .isNotNull("match_value")
                .ne("match_value", "")
                .orderByDesc("priority"));
    }

    /**
     * 筛选符合条件的回复规则
     *
     *
     * @param accountId 公众号 account_id
     * @param exactMatch 是否精确匹配
     * @param keywords   关键词
     * @return 规则列表
     */
    @Override
    public List<MsgReplyRule> getMatchedRules(String accountId, boolean exactMatch, String keywords) {
        LocalTime now = LocalTime.now();
        return this.getValidRules().stream()
                .filter(rule->isTrigger(rule, MsgReplyRule.TRIGGER_KEYWORD)) // 欢迎语/收尾提醒不参与关键词匹配
                .filter(rule->!MsgReplyRule.REPLY_TYPE_FORWARD.equals(rule.getReplyType())) // 转发规则由 MsgForwardService 处理
                .filter(rule->belongsTo(rule, accountId)) // 检测是否是对应公众号的规则，account_id 为空则为通用规则
                .filter(rule->isEffectiveAt(rule, now))
                .filter(rule->isMatch(exactMatch || rule.isExactMatch(),rule.getMatchValue().split(","),keywords)) //检测是否符合匹配规则
                .collect(Collectors.toList());
    }

    @Override
    public List<MsgReplyRule> getMatchedForwardRules(String accountId, String eventType, String scene) {
        LocalTime now = LocalTime.now();
        return this.getValidForwardRules().stream()
                .filter(rule->belongsTo(rule, accountId))
                .filter(rule->isEffectiveAt(rule, now))
                .filter(rule->isForwardEventMatch(rule, eventType, scene))
                .collect(Collectors.toList());
    }

    @Override
    public List<MsgReplyRule> listByTrigger(String accountId, String triggerType) {
        LocalTime now = LocalTime.now();
        return msgReplyRuleMapper.selectList(new QueryWrapper<MsgReplyRule>()
                        .eq("status", 1)
                        .eq("trigger_type", triggerType)
                        .orderByDesc("priority")
                        .orderByAsc("rule_id"))
                .stream()
                .filter(rule -> belongsTo(rule, accountId))
                .filter(rule -> isEffectiveAt(rule, now))
                .collect(Collectors.toList());
    }

    /** 规则属于该公众号，或是通用规则（account_id 为空） */
    private static boolean belongsTo(MsgReplyRule rule, String accountId) {
        return !StringUtils.hasText(rule.getAccountId()) || rule.getAccountId().equals(accountId);
    }

    /**
     * 触发类型比较。存量数据与老接口不传时为空，按 keyword 处理。
     */
    private static boolean isTrigger(MsgReplyRule rule, String triggerType) {
        String actual = StringUtils.hasText(rule.getTriggerType())
                ? rule.getTriggerType() : MsgReplyRule.TRIGGER_KEYWORD;
        return triggerType.equals(actual);
    }

    /**
     * 启用中的转发规则。取消关注允许没有匹配内容，所以这里不能复用 getValidRules 里对 match_value 的过滤。
     */
    private List<MsgReplyRule> getValidForwardRules() {
        return msgReplyRuleMapper.selectList(
            new QueryWrapper<MsgReplyRule>()
                .eq("status", 1)
                .eq("reply_type", MsgReplyRule.REPLY_TYPE_FORWARD)
                .orderByDesc("priority"));
    }

    /**
     * 转发规则是否命中当前事件。
     *
     * 取消关注没有场景值，只按事件类型匹配，规则必须显式选 unsubscribe，匹配内容不参与。
     * 关注和扫码带场景值：规则的事件类型为空或与当前事件一致，且场景值按匹配方式命中。
     */
    private static boolean isForwardEventMatch(MsgReplyRule rule, String eventType, String scene) {
        if (WxConsts.EventType.UNSUBSCRIBE.equals(eventType)) {
            return WxConsts.EventType.UNSUBSCRIBE.equals(rule.getEventType());
        }
        if (!StringUtils.hasText(scene)) {
            return false;
        }
        if (StringUtils.hasText(rule.getEventType()) && !rule.getEventType().equals(eventType)) {
            return false;
        }
        return isMatchByMode(rule, scene);
    }

    private static boolean isEffectiveAt(MsgReplyRule rule, LocalTime now) {
        return (null == rule.getEffectTimeStart() || rule.getEffectTimeStart().toLocalTime().isBefore(now))
                && (null == rule.getEffectTimeEnd() || rule.getEffectTimeEnd().toLocalTime().isAfter(now));
    }

    /**
     * 转发规则的匹配。matchMode 为空时沿用 exactMatch：精确或包含。
     */
    private static boolean isMatchByMode(MsgReplyRule rule, String scene) {
        String mode = rule.getMatchMode() != null ? rule.getMatchMode()
                : (rule.isExactMatch() ? "exact" : "contains");
        for (String words : rule.getMatchValue().split(",")) {
            if (words.isEmpty()) {
                continue;
            }
            switch (mode) {
                case "exact":
                    if (words.equals(scene)) return true;
                    break;
                case "prefix":
                    if (scene.startsWith(words)) return true;
                    break;
                case "contains":
                    if (scene.contains(words)) return true;
                    break;
                default:
                    break;
            }
        }
        return false;
    }

    /**
     * 检测文字是否匹配规则
     * 精确匹配时，需关键词与规则词语一致
     * 非精确匹配时，检测文字需包含任意一个规则词语
     *
     * @param exactMatch 是否精确匹配
     * @param ruleWords  规则列表
     * @param checkWords 需检测的文字
     * @return
     */
    public static boolean isMatch(boolean exactMatch, String[] ruleWords, String checkWords) {
        if (!StringUtils.hasText(checkWords)) {
            return false;
        }
        for (String words : ruleWords) {
            if (exactMatch && words.equals(checkWords)) {
                return true;//精确匹配，需关键词与规则词语一致
            }
            if (!exactMatch && checkWords.contains(words)) {
                return true;//模糊匹配
            }
        }
        return false;
    }
}
