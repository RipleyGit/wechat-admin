package site.bleem.wechat.modules.wx.service;

import java.util.Date;

/**
 * 窗口重开欢迎语与会话收尾提醒。
 * <p>
 * 两条行为都挂在自动回复规则表上（trigger_type = window_open / window_closing），
 * 但触发点不在关键词匹配里：
 * <ul>
 *   <li>欢迎语：粉丝发来消息、且距上次真实互动超过 48 小时（微信窗口重开）时发送；</li>
 *   <li>收尾提醒：本轮已发满 N-1 条客服消息，或窗口剩余不足 X 小时，两者任一满足时发送。
 *       条件检查由 Redis 延迟队列驱动，见 {@link #pollDueTasks(int)}。</li>
 * </ul>
 * 微信客服消息每用户每轮上限 5 条，欢迎语和提醒本身都占额度。
 */
public interface WindowNoticeService {

    /**
     * 入站消息处理：判定窗口是否重开，并刷新本轮的收尾提醒任务。
     * 只应由粉丝主动发来的消息调用（event 不算）。
     *
     * @param appid   公众号
     * @param openid  粉丝
     * @param msgTime 消息时间，为空按当前时间
     */
    void onInbound(String appid, String openid, Date msgTime);

    /**
     * 处理一批到期的收尾提醒任务：命中条件则发送提醒，否则重新排队。
     *
     * @param limit 单次最多处理的任务数，避免一次扫描阻塞太久
     * @return 实际处理的任务数
     */
    int pollDueTasks(int limit);
}
