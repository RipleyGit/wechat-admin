package site.bleem.wechat.modules.wx.service;

import com.baomidou.mybatisplus.extension.service.IService;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.modules.wx.entity.MsgReplyRule;

import java.util.List;
import java.util.Map;

public interface MsgReplyRuleService extends IService<MsgReplyRule> {
    /**
     * 分页查询用户数据
     * @param params 查询参数
     * @return PageUtils 分页结果
     */
    PageUtils queryPage(Map<String, Object> params);

    /**
     * 保存自动回复规则
     *
     * @param msgReplyRule
     */

    @Override
    boolean save(MsgReplyRule msgReplyRule);

    /**
     * 获取所有的回复规则
     *
     * @return
     */
    List<MsgReplyRule> getRules();

    /**
     * 获取当前时段内所有有效的回复规则
     *
     * @return 有效的规则列表
     */
    List<MsgReplyRule> getValidRules();

    /**
     * 筛选符合条件的回复规则
     *
     *
     * @param accountId
     * @param exactMatch 是否精确匹配
     * @param keywords   关键词
     * @return 规则列表
     */
    List<MsgReplyRule> getMatchedRules(String accountId, boolean exactMatch, String keywords);

    /**
     * 筛选命中场景值的转发规则
     *
     * @param accountId     公众号appid
     * @param eventType SCAN 或 subscribe
     * @param scene     场景值（已去掉 qrscene_ 前缀）
     * @return 规则列表
     */
    List<MsgReplyRule> getMatchedForwardRules(String accountId, String eventType, String scene);

    /**
     * 按触发类型取当前生效的规则（窗口重开欢迎语 / 会话收尾提醒）
     *
     * 与 {@link #getMatchedRules} 的区别：不按关键词匹配，也不要求 match_value 非空。
     * appid 为空的历史规则视为通用规则。
     *
     * @param accountId       公众号 appid
     * @param triggerType {@link MsgReplyRule#TRIGGER_WINDOW_OPEN} 等
     * @return 启用中、在生效时段内的规则，按 priority 倒序
     */
    List<MsgReplyRule> listByTrigger(String accountId, String triggerType);
}
