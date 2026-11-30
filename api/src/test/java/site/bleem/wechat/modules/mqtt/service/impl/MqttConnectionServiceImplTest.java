package site.bleem.wechat.modules.mqtt.service.impl;

import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttSecurityException;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import site.bleem.wechat.modules.mqtt.dao.MqttSubscriptionMapper;
import site.bleem.wechat.modules.mqtt.service.MqttForwardService;
import site.bleem.wechat.modules.mqtt.service.MqttSseService;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 不依赖 Spring 和真实 broker 的单元测试。
 *
 * 回归的是线上事故：broker 连不上/拒绝认证时，旧实现每次重试都泄漏线程，
 * 跑一天累积上千个线程。这里用一个必然连不上的地址高速重试，断言线程数不增长。
 */
class MqttConnectionServiceImplTest {

    private MqttConnectionServiceImpl newService(String brokerUrl, long baseMs, long maxMs) {
        MqttConnectionServiceImpl s = new MqttConnectionServiceImpl(
                Mockito.mock(MqttSubscriptionMapper.class),
                Mockito.mock(MqttSseService.class),
                Mockito.mock(MqttForwardService.class));
        ReflectionTestUtils.setField(s, "enabled", true);
        ReflectionTestUtils.setField(s, "brokerUrl", brokerUrl);
        ReflectionTestUtils.setField(s, "clientIdPrefix", "unit-test");
        ReflectionTestUtils.setField(s, "username", "");
        ReflectionTestUtils.setField(s, "password", "");
        ReflectionTestUtils.setField(s, "keepAlive", 60);
        ReflectionTestUtils.setField(s, "connectTimeout", 2);
        ReflectionTestUtils.setField(s, "autoReconnect", true);
        ReflectionTestUtils.setField(s, "cleanSession", true);
        ReflectionTestUtils.setField(s, "retryBaseMs", baseMs);
        ReflectionTestUtils.setField(s, "retryMaxMs", maxMs);
        return s;
    }

    /** 当前存活的、和 MQTT 重连相关的线程：Paho 自己的（"MQTT ..."）加我们的调度/回调线程 */
    private static long mqttThreads() {
        long n = 0;
        for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
            String name = e.getKey().getName();
            if (e.getKey().isAlive() && (name.startsWith("MQTT ") || name.startsWith("mqtt-"))) n++;
        }
        return n;
    }

    @Test
    void unreachableBrokerDoesNotLeakThreads() throws Exception {
        long before = mqttThreads();
        // 127.0.0.1:1 必然连接被拒
        MqttConnectionServiceImpl s = newService("tcp://127.0.0.1:1", 20, 40);
        s.init();
        try {
            long max = 0;
            long deadline = System.currentTimeMillis() + 3000; // 3 秒内会重试几十次
            while (System.currentTimeMillis() < deadline) {
                max = Math.max(max, mqttThreads() - before);
                Thread.sleep(25);
            }
            // 允许：1 个调度线程 + 4 个回调线程（懒创建，这里通常是 0）+ 一次在途尝试的 Paho 线程。
            // 旧实现下这个数会随重试次数线性增长。
            assertTrue(max <= 12, "重试期间 MQTT 相关线程峰值 " + max + "，疑似泄漏");
        } finally {
            s.shutdown();
        }
        Thread.sleep(500);
        assertEquals(before, mqttThreads(), "shutdown 之后不应残留 MQTT 线程");
    }

    @Test
    void shutdownStopsRetrying() throws Exception {
        MqttConnectionServiceImpl s = newService("tcp://127.0.0.1:1", 20, 40);
        s.init();
        Thread.sleep(200);
        s.shutdown();
        long after = mqttThreads();
        Thread.sleep(300);
        assertEquals(after, mqttThreads());
        assertFalse(s.isConnected());
    }

    @Test
    void backoffDoublesAndIsCapped() {
        MqttConnectionServiceImpl s = newService("tcp://127.0.0.1:1", 5_000, 300_000);
        Exception net = new MqttException(MqttException.REASON_CODE_SERVER_CONNECT_ERROR);
        assertEquals(5_000, s.delayAfterFailure(net, 1));
        assertEquals(10_000, s.delayAfterFailure(net, 2));
        assertEquals(20_000, s.delayAfterFailure(net, 3));
        assertEquals(300_000, s.delayAfterFailure(net, 10));
        assertEquals(300_000, s.delayAfterFailure(net, 500)); // 位移不能溢出
    }

    @Test
    void authFailureUsesMaxIntervalImmediately() {
        MqttConnectionServiceImpl s = newService("tcp://127.0.0.1:1", 5_000, 300_000);
        assertEquals(300_000, s.delayAfterFailure(
                new MqttSecurityException(MqttException.REASON_CODE_NOT_AUTHORIZED), 1));
        assertEquals(300_000, s.delayAfterFailure(
                new MqttException(MqttException.REASON_CODE_FAILED_AUTHENTICATION), 1));
        assertTrue(MqttConnectionServiceImpl.isAuthFailure(
                new MqttException(MqttException.REASON_CODE_INVALID_CLIENT_ID)));
        assertFalse(MqttConnectionServiceImpl.isAuthFailure(new java.io.IOException("x")));
    }
}
