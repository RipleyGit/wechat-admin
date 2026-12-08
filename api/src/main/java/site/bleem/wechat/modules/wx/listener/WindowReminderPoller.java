package site.bleem.wechat.modules.wx.listener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import site.bleem.wechat.modules.wx.service.WindowNoticeService;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 会话收尾提醒的驱动线程。
 * <p>
 * 项目没有开 {@code @EnableScheduling}，这里自己起一个单线程定时器，每 30 秒扫一次
 * Redis 延迟队列。用单线程而不是复用 {@code TaskExcutor}，是为了让同一批任务串行处理，
 * 避免两个线程同时给一个粉丝发消息。
 * <p>
 * 多实例部署时 {@code ZREM} 的返回值保证同一个任务只有一个实例处理。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WindowReminderPoller {

    private static final long INTERVAL_SECONDS = 30;
    /** 一轮最多处理多少条，剩下的等下一轮，避免一次扫描拖太久 */
    private static final int BATCH_LIMIT = 200;

    private final WindowNoticeService windowNoticeService;

    private ScheduledExecutorService scheduler;

    @PostConstruct
    public void start() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "window-reminder");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::poll, INTERVAL_SECONDS, INTERVAL_SECONDS, TimeUnit.SECONDS);
        log.info("[会话提醒] 定时器已启动，间隔 {} 秒", INTERVAL_SECONDS);
    }

    private void poll() {
        try {
            int handled = windowNoticeService.pollDueTasks(BATCH_LIMIT);
            if (handled > 0) {
                log.debug("[会话提醒] 本轮处理 {} 个任务", handled);
            }
        } catch (Exception e) {
            // 单次失败不能让定时任务停掉（scheduleWithFixedDelay 遇异常会终止后续调度）
            log.error("[会话提醒] 定时任务异常", e);
        }
    }

    @PreDestroy
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }
}
