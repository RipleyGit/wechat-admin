package site.bleem.wechat.modules.mqtt.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallback;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.MqttSecurityException;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import site.bleem.wechat.modules.mqtt.dao.MqttSubscriptionMapper;
import site.bleem.wechat.modules.mqtt.dto.MqttForwardStatus;
import site.bleem.wechat.modules.mqtt.entity.MqttSubscription;
import site.bleem.wechat.modules.mqtt.service.MqttConnectionService;
import site.bleem.wechat.modules.mqtt.service.MqttForwardService;
import site.bleem.wechat.modules.mqtt.service.MqttSseService;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 见 {@link MqttConnectionService}。
 *
 * 用 Paho v3（JDK 8 可用）。连接用 wss，证书不校验（信任任意服务端证书），
 * 兼容自签与公信 CA——已与用户确认，这条连接不涉及用户隐私数据的中间人风险
 * 评估，优先兼容性。
 *
 * <h3>重连设计（2026-11-30 重写，修线程泄漏）</h3>
 * 旧实现的问题：建连失败后每 30 秒 new 一个调度器、new 一个 MqttClient，
 * 两者都从不关闭；同时还开着 Paho 自带的 automaticReconnect，两套重连并存。
 * 认证被拒（Not authorized）时每次都留下一批 Paho 收发/回调线程，
 * 跑一天累积到上千个线程，把整台机器的内存挤光。现在：
 * <ul>
 *   <li>只有<b>一个</b>常驻的重连调度线程，应用关闭时才结束；</li>
 *   <li>关掉 Paho 自带的 automaticReconnect，重连只由本类负责；</li>
 *   <li>每次尝试用全新的 MqttClient，失败/断线后一定 {@code disconnectForcibly + close(true)}，
 *       不复用旧客户端（复用会触发 Paho 的 "Already connected" 管道残留）；</li>
 *   <li>重试带指数退避，认证被拒直接按最大间隔重试（账号不改，重试没有意义）；</li>
 *   <li>同一时刻最多一个待执行的重连任务，多处触发不会叠加；</li>
 *   <li>建连放到后台线程，不再阻塞应用启动最长 30 秒。</li>
 * </ul>
 */
@Slf4j
@Service
public class MqttConnectionServiceImpl implements MqttConnectionService {

    @Value("${mqtt.enabled:true}")
    private boolean enabled;
    @Value("${mqtt.broker-url:wss://mqtt.bleem.site:443}")
    private String brokerUrl;
    @Value("${mqtt.client-id-prefix:wechat-admin}")
    private String clientIdPrefix;
    @Value("${mqtt.username:}")
    private String username;
    @Value("${mqtt.password:}")
    private String password;
    @Value("${mqtt.keep-alive:60}")
    private int keepAlive;
    @Value("${mqtt.connect-timeout:30}")
    private int connectTimeout;
    /** 掉线/建连失败后是否由本类自动重连（Paho 自带的重连一律不用） */
    @Value("${mqtt.auto-reconnect:true}")
    private boolean autoReconnect;
    @Value("${mqtt.clean-session:true}")
    private boolean cleanSession;
    /** 重连退避的起始间隔，逐次翻倍 */
    @Value("${mqtt.retry-base-ms:5000}")
    private long retryBaseMs;
    /** 重连退避上限；认证被拒时直接用这个间隔 */
    @Value("${mqtt.retry-max-ms:300000}")
    private long retryMaxMs;

    /** 回调线程池：队列满了丢最新的消息，不让积压无限吃内存 */
    private static final int CALLBACK_THREADS = 4;
    private static final int CALLBACK_QUEUE = 1000;

    private final MqttSubscriptionMapper subscriptionMapper;
    private final MqttSseService sseService;
    private final MqttForwardService forwardService;

    private final ThreadPoolExecutor callbackExecutor;
    private final AtomicLong dropped = new AtomicLong();
    /** 唯一的重连调度线程 */
    private final ScheduledExecutorService scheduler;

    /** 当前客户端；只在 tryConnect 里换。回调里用它判断自己是不是过期的旧客户端 */
    private volatile MqttClient client;
    private volatile boolean closed;
    /** 待执行的重连任务，同一时刻最多一个。受 this 保护 */
    private ScheduledFuture<?> pending;
    /** 连续失败次数，建连成功清零。只在 scheduler 线程里读写 */
    private int failures;

    public MqttConnectionServiceImpl(MqttSubscriptionMapper subscriptionMapper,
                                      MqttSseService sseService,
                                      MqttForwardService forwardService) {
        this.subscriptionMapper = subscriptionMapper;
        this.sseService = sseService;
        this.forwardService = forwardService;

        RejectedExecutionHandler dropAndCount = (r, ex) -> {
            long n = dropped.incrementAndGet();
            if (n == 1 || n % 100 == 0) {
                log.warn("[MQTT] 回调队列已满（{}），丢弃消息，累计丢弃 {} 条", CALLBACK_QUEUE, n);
            }
        };
        this.callbackExecutor = new ThreadPoolExecutor(
                CALLBACK_THREADS, CALLBACK_THREADS, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(CALLBACK_QUEUE),
                daemonThreads("mqtt-callback"), dropAndCount);

        ScheduledThreadPoolExecutor s = new ScheduledThreadPoolExecutor(1, daemonThreads("mqtt-reconnect"));
        s.setRemoveOnCancelPolicy(true);
        this.scheduler = s;
    }

    private static ThreadFactory daemonThreads(String prefix) {
        AtomicInteger seq = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, prefix + "-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    @PostConstruct
    public void init() {
        if (!enabled) {
            log.warn("[MQTT] mqtt.enabled=false，不建立连接");
            return;
        }
        // 放到后台建连：broker 不可达时 connect 最长阻塞 connect-timeout 秒，不能拖慢应用启动
        scheduleConnect(0);
    }

    // ---------------------------------------------------------------- 重连

    /** 安排一次建连。已有待执行的任务就不再叠加 */
    private synchronized void scheduleConnect(long delayMs) {
        if (closed) return;
        if (pending != null && !pending.isDone()) return;
        try {
            pending = scheduler.schedule(this::tryConnect, delayMs, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // 调度器已关闭（应用停机中）
        }
    }

    private void tryConnect() {
        synchronized (this) {
            pending = null; // 本任务已经开始，允许在失败时再排下一次
        }
        if (closed || isConnected()) return;

        // 清掉上一个已经掉线的客户端，不复用
        MqttClient old = this.client;
        if (old != null) {
            this.client = null;
            discard(old);
        }

        MqttClient c = null;
        try {
            c = newClient();
            this.client = c;
            c.connect(buildOptions());
            if (closed) { // 建连期间应用正好在停机
                discard(c);
                this.client = null;
                return;
            }
            if (failures > 0) log.info("[MQTT] 经过 {} 次失败后重新连上", failures);
            failures = 0;
            log.info("[MQTT] 连接成功: {}", brokerUrl);
            restoreSubscriptions(c);
        } catch (Exception e) {
            if (c != null) {
                if (this.client == c) this.client = null;
                discard(c);
            }
            failures++;
            long delay = delayAfterFailure(e, failures);
            logFailure(e, delay);
            if (autoReconnect) scheduleConnect(delay);
        }
    }

    /** 退避间隔：认证类失败直接用上限，其余 base × 2^(n-1)，封顶 */
    long delayAfterFailure(Exception e, int failureCount) {
        if (isAuthFailure(e)) return retryMaxMs;
        int shift = Math.min(Math.max(failureCount - 1, 0), 20);
        long d = retryBaseMs << shift;
        return d <= 0 || d > retryMaxMs ? retryMaxMs : d;
    }

    static boolean isAuthFailure(Throwable e) {
        if (e instanceof MqttSecurityException) return true;
        if (e instanceof MqttException) {
            int rc = ((MqttException) e).getReasonCode();
            return rc == MqttException.REASON_CODE_FAILED_AUTHENTICATION
                    || rc == MqttException.REASON_CODE_NOT_AUTHORIZED
                    || rc == MqttException.REASON_CODE_INVALID_CLIENT_ID;
        }
        return false;
    }

    private void logFailure(Exception e, long delayMs) {
        if (isAuthFailure(e)) {
            log.error("[MQTT] broker 拒绝了认证（{}）。请检查 MQTT_USERNAME / MQTT_PASSWORD。{} 秒后再试，第 {} 次失败",
                    e.getMessage(), delayMs / 1000, failures);
        } else if (failures == 1) {
            log.error("[MQTT] 建连失败，{} 毫秒后重试", delayMs, e); // 只有第一次带堆栈，避免刷屏
        } else {
            log.warn("[MQTT] 建连仍失败（第 {} 次）：{}，{} 毫秒后重试", failures, e.getMessage(), delayMs);
        }
    }

    /**
     * 彻底释放一个客户端：强制断开 + close(true)。每个 MqttClient 内部有收/发/回调线程，
     * 不 close 它们就一直留着，这正是之前线程泄漏的来源。
     */
    private void discard(MqttClient c) {
        try {
            c.disconnectForcibly(0, 0);
        } catch (Exception ignore) {
            // 没连上时 disconnectForcibly 会抛，不影响后面的 close
        }
        try {
            c.close(true);
        } catch (Exception e) {
            log.debug("[MQTT] 关闭旧客户端出错: {}", e.getMessage());
        }
    }

    private MqttClient newClient() throws MqttException {
        // 随机后缀：同一 clientId 被两个连接同时使用时 broker 会互相踢掉
        // （例如本地 dev 和线上都读同一份 Nacos 配置）
        String clientId = clientIdPrefix + "-" + UUID.randomUUID().toString().substring(0, 8);
        MqttClient c = new MqttClient(brokerUrl, clientId, new MemoryPersistence());
        c.setCallback(new MqttCallback() {
            @Override
            public void connectionLost(Throwable cause) {
                if (c != client || closed) return; // 过期的旧客户端，忽略
                log.warn("[MQTT] 连接断开: {}", cause == null ? "" : cause.getMessage());
                if (autoReconnect) scheduleConnect(retryBaseMs);
            }

            @Override
            public void messageArrived(String topic, MqttMessage message) {
                String payload = new String(message.getPayload(), StandardCharsets.UTF_8);
                int qos = message.getQos();
                boolean retained = message.isRetained();
                // 不在 Paho 回调线程里干活：转发要调微信接口，阻塞会让后续消息收不到
                callbackExecutor.execute(() -> handleMessage(topic, qos, payload, retained));
            }

            @Override
            public void deliveryComplete(IMqttDeliveryToken token) {
                // 发布确认（QoS 1/2），这里不需要额外处理
            }
        });
        return c;
    }

    private MqttConnectOptions buildOptions() throws Exception {
        MqttConnectOptions options = new MqttConnectOptions();
        options.setCleanSession(cleanSession);
        // 关键：不用 Paho 自带的重连，重连只由本类负责，避免两套机制并存
        options.setAutomaticReconnect(false);
        options.setKeepAliveInterval(keepAlive);
        options.setConnectionTimeout(connectTimeout);
        if (StringUtils.hasText(username)) options.setUserName(username);
        if (StringUtils.hasText(password)) options.setPassword(password.toCharArray());
        if (brokerUrl.startsWith("wss://") || brokerUrl.startsWith("ssl://")) {
            options.setSocketFactory(trustAllSocketFactory());
        }
        return options;
    }

    /**
     * retained=true 是订阅时 broker 重放的保留消息（每次重启/重连都会再来一遍），
     * 不是新消息。照常推给 SSE 实时页，但不转发微信：客服消息有下行条数上限（45047），
     * 重放会把额度白白耗光。
     */
    private void handleMessage(String topic, int qos, String payload, boolean retained) {
        // 先推消息再转发：转发要逐个调用微信接口，慢的时候要几秒，不能让它拖住消息上屏。
        // msgId 把后续到达的转发结果和这条消息对起来。
        String msgId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        try {
            sseService.broadcast("in", topic, qos, msgId, payload);
        } catch (Exception e) {
            log.error("[MQTT] SSE 广播失败 topic={}", topic, e);
        }
        if (retained) {
            log.info("[MQTT] 跳过转发订阅时重放的保留消息 topic={}", topic);
            return;
        }
        try {
            List<MqttForwardStatus> statuses = forwardService.onMessage(topic, payload);
            if (statuses != null && !statuses.isEmpty()) {
                sseService.broadcastForwardStatus(msgId, statuses);
            }
        } catch (Exception e) {
            log.error("[MQTT] 转发处理失败 topic={}", topic, e);
        }
    }

    private void restoreSubscriptions(MqttClient c) {
        List<MqttSubscription> subs = subscriptionMapper.selectList(
                new QueryWrapper<MqttSubscription>().eq("enabled", 1));
        for (MqttSubscription s : subs) {
            try {
                c.subscribe(s.getTopic(), s.getQos() == null ? 0 : s.getQos());
                log.info("[MQTT] 恢复订阅 topic={} qos={}", s.getTopic(), s.getQos());
            } catch (MqttException e) {
                log.error("[MQTT] 恢复订阅失败 topic={}", s.getTopic(), e);
            }
        }
    }

    // ---------------------------------------------------------------- 对外接口

    @Override
    public boolean isConnected() {
        MqttClient c = this.client;
        return c != null && c.isConnected();
    }

    @Override
    public void subscribe(MqttSubscription subscription) {
        MqttClient c = this.client;
        if (c == null || !c.isConnected()) {
            log.warn("[MQTT] 未连接，跳过订阅 topic={}，重连后会统一恢复", subscription.getTopic());
            return;
        }
        try {
            c.subscribe(subscription.getTopic(), subscription.getQos() == null ? 0 : subscription.getQos());
        } catch (MqttException e) {
            log.error("[MQTT] 订阅失败 topic={}", subscription.getTopic(), e);
        }
    }

    @Override
    public void unsubscribe(String topic) {
        MqttClient c = this.client;
        if (c == null || !c.isConnected()) return;
        try {
            c.unsubscribe(topic);
        } catch (MqttException e) {
            log.error("[MQTT] 取消订阅失败 topic={}", topic, e);
        }
    }

    @Override
    public void publish(String topic, byte[] payload, int qos, boolean retain) throws Exception {
        MqttClient c = this.client;
        if (c == null || !c.isConnected()) {
            throw new IllegalStateException("MQTT 未连接，无法发布");
        }
        MqttMessage message = new MqttMessage(payload);
        message.setQos(qos);
        message.setRetained(retain);
        c.publish(topic, message);
        sseService.broadcast("out", topic, qos, null, new String(payload, StandardCharsets.UTF_8));
    }

    @PreDestroy
    public void shutdown() {
        closed = true;
        scheduler.shutdownNow();
        callbackExecutor.shutdown();
        MqttClient c = this.client;
        this.client = null;
        if (c != null) discard(c);
    }

    /** 信任任意服务端证书。仅用于这条 MQTT 连接，不影响应用内其他 HTTPS 调用 */
    private static SSLSocketFactory trustAllSocketFactory() throws Exception {
        TrustManager[] trustAll = new TrustManager[]{new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) {}
            public void checkServerTrusted(X509Certificate[] chain, String authType) {}
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }};
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, trustAll, new SecureRandom());
        return ctx.getSocketFactory();
    }
}
