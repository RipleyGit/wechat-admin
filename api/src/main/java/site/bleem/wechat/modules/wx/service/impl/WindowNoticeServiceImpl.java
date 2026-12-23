package site.bleem.wechat.modules.wx.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import me.chanjar.weixin.common.api.WxConsts;
import me.chanjar.weixin.mp.api.WxMpService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import site.bleem.wechat.config.TaskExcutor;
import site.bleem.wechat.modules.wx.entity.MsgReplyRule;
import site.bleem.wechat.modules.wx.entity.WxMsg;
import site.bleem.wechat.modules.wx.entity.WxMsgSession;
import site.bleem.wechat.modules.wx.service.FanMessageService;
import site.bleem.wechat.modules.wx.service.MsgReplyRuleService;
import site.bleem.wechat.modules.wx.service.MsgReplyService;
import site.bleem.wechat.modules.wx.service.WindowNoticeService;
import site.bleem.wechat.modules.wx.service.WxMsgService;
import site.bleem.wechat.modules.wx.service.WxMsgSessionService;

import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 见 {@link WindowNoticeService}。
 *
 * <h3>为什么用 Redis 延迟队列</h3>
 * 收尾提醒既要看"已发条数"，又要看"窗口剩余时间"，而后者只有到点才知道。用 ZSET 存
 * 下次检查时间，应用重启后任务还在；条件没满足就再排一个，满足或窗口关闭就移除。
 *
 * <h3>状态键</h3>
 * <ul>
 *   <li>{@code wx:win:task} ZSET，member = appid|openid，score = 下次检查时间</li>
 *   <li>{@code wx:win:reminded:{appid}:{openid}} 本轮已经提醒过；值是窗口起点（last_in_time）,
 *       粉丝再发消息后窗口起点变化，自然进入新一轮</li>
 *   <li>{@code wx:win:welcome:{appid}:{openid}:{上次互动时间}} 欢迎语去重，同一轮只发一次</li>
 *   <li>{@code wx:win:lock:{appid}:{openid}} 短锁，防同一用户并发消息重复处理</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WindowNoticeServiceImpl implements WindowNoticeService {

    /** 微信每用户每轮客服消息上限。计数到了就不要再试，只会拿到 45047 */
    private static final int MAX_KEFU_PER_WINDOW = 5;
    private static final long HOUR_MILLIS = 60L * 60 * 1000;

    private static final String TASK_KEY = "wx:win:task";
    private static final String LOCK_PREFIX = "wx:win:lock:";
    private static final String REMINDED_PREFIX = "wx:win:reminded:";
    private static final String WELCOME_PREFIX = "wx:win:welcome:";

    private final WxMsgSessionService wxMsgSessionService;
    private final WxMsgService wxMsgService;
    private final MsgReplyRuleService msgReplyRuleService;
    private final MsgReplyService msgReplyService;
    private final WxMpService wxMpService;
    private final StringRedisTemplate redisTemplate;
    private final site.bleem.wechat.modules.wx.service.WxAccountService wxAccountService;
    private final site.bleem.wechat.modules.wx.service.WxUserService wxUserService;

    /*
     * 入口和 Redis 状态键按 appid/openid：触发源是微信推送，键本身 48 小时内过期，
     * 改格式会让已排队的提醒任务对不上。读库（会话、已发条数、规则）按 account_id/user_id。
     */
    private WxMsgSession sessionOf(String appid, String openid) {
        return wxMsgSessionService.getSession(wxAccountService.accountIdOf(appid),
                wxUserService.ensureUserId(appid, openid));
    }

    private List<MsgReplyRule> rulesOf(String appid, String triggerType) {
        return msgReplyRuleService.listByTrigger(wxAccountService.accountIdOf(appid), triggerType);
    }

    /** 多条规则依次发送的间隔，和自动回复共用同一个配置 */
    @Value("${wx.mp.autoReplyInterval:1000}")
    private long replyInterval;

    @Override
    public void onInbound(String appid, String openid, Date msgTime) {
        if (!StringUtils.hasText(appid) || !StringUtils.hasText(openid)) {
            return;
        }
        long now = System.currentTimeMillis();
        long time = msgTime == null ? now : msgTime.getTime();
        String lockKey = LOCK_PREFIX + appid + ":" + openid;
        Boolean locked = redisTemplate.opsForValue().setIfAbsent(lockKey, "1", Duration.ofSeconds(5));
        if (!Boolean.TRUE.equals(locked)) {
            return;
        }
        try {
            WxMsgSession session = sessionOf(appid, openid);
            Date lastInTime = session == null ? null : session.getLastInTime();
            if (windowWasClosed(lastInTime, time)) {
                sendByTrigger(appid, openid, MsgReplyRule.TRIGGER_WINDOW_OPEN,
                        WELCOME_PREFIX + appid + ":" + openid + ":"
                                + (lastInTime == null ? 0 : lastInTime.getTime()));
            }
            scheduleReminder(appid, openid, now);
        } catch (Exception e) {
            log.error("[会话提醒] 入站处理失败 appid={} openid={}", appid, openid, e);
        } finally {
            redisTemplate.delete(lockKey);
        }
    }

    /**
     * 窗口是否刚刚重开：上次真实互动为空，或距本条消息已超过 48 小时。
     * <p>
     * 调用点保证本方法先于消息入库执行（见 LogHandler），所以这里的 last_in_time 是本条
     * 消息之前的旧值。仍保留 msgTime 比较，是为了兼容微信重试、并发投递这类时序错乱：
     * 那时宁可漏发一条欢迎语，也不要给窗口内的活跃用户重复发。
     */
    private static boolean windowWasClosed(Date lastInTime, long msgTime) {
        if (lastInTime == null) {
            return true;
        }
        return msgTime - lastInTime.getTime() > FanMessageService.INTERACT_WINDOW_MILLIS;
    }

    /** 每条入站消息都刷新提醒任务：覆盖 score，本轮只保留一个任务 */
    private void scheduleReminder(String appid, String openid, long now) {
        String member = appid + "|" + openid;
        List<MsgReplyRule> rules = rulesOf(appid, MsgReplyRule.TRIGGER_WINDOW_CLOSING);
        if (rules.isEmpty()) {
            redisTemplate.opsForZSet().remove(TASK_KEY, member);
            return;
        }
        int minutes = intOr(rules.get(0).getRecheckMinutes(), 10);
        redisTemplate.opsForZSet().add(TASK_KEY, member, now + minutes * 60_000L);
    }

    @Override
    public int pollDueTasks(int limit) {
        long now = System.currentTimeMillis();
        Set<String> due = redisTemplate.opsForZSet().rangeByScore(TASK_KEY, 0, now, 0, limit);
        if (due == null || due.isEmpty()) {
            return 0;
        }
        int handled = 0;
        for (String member : due) {
            // 先移除再接任务：多实例部署时只有一个实例能拿到它
            Long removed = redisTemplate.opsForZSet().remove(TASK_KEY, member);
            if (removed == null || removed == 0) {
                continue;
            }
            try {
                handleDueTask(member, now);
                handled++;
            } catch (Exception e) {
                log.error("[会话提醒] 处理任务失败 member={}", member, e);
            }
        }
        return handled;
    }

    private void handleDueTask(String member, long now) {
        int sep = member.indexOf('|');
        if (sep <= 0) {
            return;
        }
        String appid = member.substring(0, sep);
        String openid = member.substring(sep + 1);
        WxMsgSession session = sessionOf(appid, openid);
        if (session == null || session.getLastInTime() == null) {
            return;
        }
        long lastInTime = session.getLastInTime().getTime();
        long remaining = lastInTime + FanMessageService.INTERACT_WINDOW_MILLIS - now;
        if (remaining <= 0) {
            return; // 窗口已关闭，再发只会拿到 45015
        }
        List<MsgReplyRule> rules = rulesOf(appid, MsgReplyRule.TRIGGER_WINDOW_CLOSING);
        if (rules.isEmpty()) {
            return;
        }
        MsgReplyRule config = rules.get(0); // 多条规则同时发送，阈值取优先级最高的一条
        String remindedKey = REMINDED_PREFIX + appid + ":" + openid;
        if (String.valueOf(lastInTime).equals(redisTemplate.opsForValue().get(remindedKey))) {
            return; // 本轮已经提醒过
        }

        int n = intOr(config.getThresholdCount(), 4);
        int remindHours = intOr(config.getRemindBeforeHours(), 6);
        int recheckMinutes = intOr(config.getRecheckMinutes(), 10);
        long sent = countSentSince(session, lastInTime);

        boolean byCount = sent >= n - 1;
        boolean byTime = remaining <= remindHours * HOUR_MILLIS;
        if (!byCount && !byTime) {
            redisTemplate.opsForZSet().add(TASK_KEY, member, now + recheckMinutes * 60_000L);
            return;
        }
        if (sent >= MAX_KEFU_PER_WINDOW) {
            log.warn("[会话提醒] 本轮客服消息额度已用尽，跳过提醒 appid={} openid={} sent={}",
                    appid, openid, sent);
            markReminded(remindedKey, lastInTime);
            return;
        }

        if (sendRules(appid, openid, rules)) {
            markReminded(remindedKey, lastInTime);
            log.info("[会话提醒] 已发送提醒 appid={} openid={} sent={} remainingMinutes={}",
                    appid, openid, sent, remaining / 60_000L);
        } else {
            redisTemplate.opsForZSet().add(TASK_KEY, member, now + recheckMinutes * 60_000L);
        }
    }

    private void markReminded(String remindedKey, long lastInTime) {
        // 比 48 小时多留一点，避免窗口边界上同一条状态过期后重复提醒
        redisTemplate.opsForValue().set(remindedKey, String.valueOf(lastInTime), Duration.ofHours(49));
    }

    /** 本轮窗口内已发出的客服消息条数。转多客服是系统记录，不占额度，要排除 */
    private long countSentSince(WxMsgSession session, long since) {
        return wxMsgService.count(new QueryWrapper<WxMsg>()
                .eq("account_id", session.getAccountId())
                .eq("user_id", session.getUserId())
                .eq("in_out", WxMsg.WxMsgInOut.OUT)
                .ne("msg_type", WxConsts.KefuMsgType.TRANSFER_CUSTOMER_SERVICE)
                .ge("create_time", new Date(since)));
    }

    /**
     * 取该触发类型下所有启用规则并逐条发送。
     *
     * @param dedupeKey 欢迎语去重键；提醒传 null，由调用方自己记状态
     * @return 是否真的发送了
     */
    private boolean sendByTrigger(String appid, String openid, String triggerType, String dedupeKey) {
        List<MsgReplyRule> rules = rulesOf(appid, triggerType);
        if (rules.isEmpty()) {
            return false;
        }
        if (dedupeKey != null
                && !Boolean.TRUE.equals(redisTemplate.opsForValue()
                        .setIfAbsent(dedupeKey, "1", Duration.ofHours(49)))) {
            return false; // 同一轮已经发过欢迎语
        }
        return sendRules(appid, openid, rules);
    }

    /** 多条规则依次发送，间隔同自动回复 */
    private boolean sendRules(String appid, String openid, List<MsgReplyRule> rules) {
        long delay = 0;
        for (MsgReplyRule rule : rules) {
            final long at = delay;
            TaskExcutor.schedule(() -> {
                // 定时线程里要自己切公众号，ThreadLocal 不跨线程
                wxMpService.switchoverTo(appid);
                msgReplyService.reply(openid, rule.getReplyType(), rule.getReplyContent());
            }, at, TimeUnit.MILLISECONDS);
            delay += replyInterval;
        }
        return !rules.isEmpty();
    }

    private static int intOr(Integer value, int fallback) {
        return value == null || value <= 0 ? fallback : value;
    }
}
