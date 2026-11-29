package site.bleem.wechat.modules.mqtt.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import site.bleem.wechat.modules.mqtt.dao.MqttSubscriptionMapper;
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
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 见 {@link MqttConnectionService}。
 *
 * 用 Paho v3（JDK 8 可用）。连接用 wss，证书不校验（信任任意服务端证书），
 * 兼容自签与公信 CA——已与用户确认，这条连接不涉及用户隐私数据的中间人风险
 * 评估，优先兼容性。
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
    @Value("${mqtt.auto-reconnect:true}")
    private boolean autoReconnect;
    @Value("${mqtt.clean-session:true}")
    private boolean cleanSession;

    private final MqttSubscriptionMapper subscriptionMapper;
    private final MqttSseService sseService;
    private final MqttForwardService forwardService;
    // 消息到达后转发走线程池，避免占住 Paho 的回调线程（阻塞会导致后续消息收不到）
    private final ExecutorService callbackExecutor = Executors.newFixedThreadPool(4);

    private volatile MqttClient client;

    public MqttConnectionServiceImpl(MqttSubscriptionMapper subscriptionMapper,
                                      MqttSseService sseService,
                                      MqttForwardService forwardService) {
        this.subscriptionMapper = subscriptionMapper;
        this.sseService = sseService;
        this.forwardService = forwardService;
    }

    @PostConstruct
    public void init() {
        if (!enabled) {
            log.warn("[MQTT] mqtt.enabled=false，不建立连接");
            return;
        }
        try {
            connect();
        } catch (Exception e) {
            // 连不上不阻止应用启动：页面的订阅管理仍可用，只是暂时收不到消息。
            // Paho 的 automaticReconnect 在首次 connect 失败后不会自动重试，
            // 这里兜底定时重试
            log.error("[MQTT] 启动时建连失败，{} 秒后重试", RETRY_SECONDS, e);
            scheduleRetry();
        }
    }

    private static final int RETRY_SECONDS = 30;

    private void scheduleRetry() {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "mqtt-retry");
            t.setDaemon(true);
            return t;
        }).schedule(() -> {
            if (isConnected()) return;
            try {
                connect();
            } catch (Exception e) {
                log.error("[MQTT] 重试建连仍失败，{} 秒后再试", RETRY_SECONDS, e);
                scheduleRetry();
            }
        }, RETRY_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
    }

    private synchronized void connect() throws Exception {
        String clientId = clientIdPrefix + "-" + System.currentTimeMillis() % 100000;
        MqttClient c = new MqttClient(brokerUrl, clientId, new MemoryPersistence());

        MqttConnectOptions options = new MqttConnectOptions();
        options.setCleanSession(cleanSession);
        options.setAutomaticReconnect(autoReconnect);
        options.setKeepAliveInterval(keepAlive);
        options.setConnectionTimeout(connectTimeout);
        if (StringUtils.hasText(username)) options.setUserName(username);
        if (StringUtils.hasText(password)) options.setPassword(password.toCharArray());
        if (brokerUrl.startsWith("wss://") || brokerUrl.startsWith("ssl://")) {
            options.setSocketFactory(trustAllSocketFactory());
        }

        c.setCallback(new MqttCallbackExtended() {
            @Override
            public void connectComplete(boolean reconnect, String serverURI) {
                log.info("[MQTT] 连接{}成功: {}", reconnect ? "重连" : "", serverURI);
                // clean-session=true 时重连后订阅会丢，这里统一（重新）订阅库里启用的全部
                restoreSubscriptions(c);
            }

            @Override
            public void connectionLost(Throwable cause) {
                log.warn("[MQTT] 连接断开，等待自动重连", cause);
            }

            @Override
            public void messageArrived(String topic, MqttMessage message) {
                String payload = new String(message.getPayload(), java.nio.charset.StandardCharsets.UTF_8);
                callbackExecutor.submit(() -> {
                    try {
                        sseService.broadcast("in", topic, message.getQos(), payload);
                    } catch (Exception e) {
                        log.error("[MQTT] SSE 广播失败 topic={}", topic, e);
                    }
                    try {
                        forwardService.onMessage(topic, payload);
                    } catch (Exception e) {
                        log.error("[MQTT] 转发处理失败 topic={}", topic, e);
                    }
                });
            }

            @Override
            public void deliveryComplete(IMqttDeliveryToken token) {
                // 发布确认（QoS 1/2），这里不需要额外处理
            }
        });

        c.connect(options);
        this.client = c;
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

    @Override
    public boolean isConnected() {
        MqttClient c = this.client;
        return c != null && c.isConnected();
    }

    @Override
    public void subscribe(MqttSubscription subscription) {
        if (!isConnected()) {
            log.warn("[MQTT] 未连接，跳过订阅 topic={}，重连后会统一恢复", subscription.getTopic());
            return;
        }
        try {
            client.subscribe(subscription.getTopic(), subscription.getQos() == null ? 0 : subscription.getQos());
        } catch (MqttException e) {
            log.error("[MQTT] 订阅失败 topic={}", subscription.getTopic(), e);
        }
    }

    @Override
    public void unsubscribe(String topic) {
        if (!isConnected()) return;
        try {
            client.unsubscribe(topic);
        } catch (MqttException e) {
            log.error("[MQTT] 取消订阅失败 topic={}", topic, e);
        }
    }

    @Override
    public void publish(String topic, byte[] payload, int qos, boolean retain) throws Exception {
        if (!isConnected()) {
            throw new IllegalStateException("MQTT 未连接，无法发布");
        }
        MqttMessage message = new MqttMessage(payload);
        message.setQos(qos);
        message.setRetained(retain);
        client.publish(topic, message);
        sseService.broadcast("out", topic, qos, new String(payload, java.nio.charset.StandardCharsets.UTF_8));
    }

    @PreDestroy
    public void shutdown() {
        callbackExecutor.shutdown();
        MqttClient c = this.client;
        if (c != null) {
            try {
                c.disconnect();
                c.close();
            } catch (MqttException e) {
                log.warn("[MQTT] 关闭连接时出错", e);
            }
        }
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
