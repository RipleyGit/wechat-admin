package site.bleem.wechat.modules.wx.service;

import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.parser.Feature;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 扫码绑定回调，契约见 pco-mgr/docs/商户微信绑定方案.md 4.1、4.2。不依赖 Spring、Redis、微信。
 * 回调地址用本机 HttpServer 模拟 pco。
 */
class ScanCallbackServiceTest {

    private static final String SECRET = "test-notify-secret";

    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    // ---------- 4.2 签名测试向量 ----------

    @Test
    void signatureMatchesContractVector() {
        String expectedBody = "{\"event\":\"merchant_bind\",\"token\":\"t0123456789abcdef0123456789abcd\","
            + "\"userId\":\"3f9a1c0e7b2d4a6c8e\",\"nickname\":\"张三\",\"headimgurl\":\"\",\"subscribe\":true,"
            + "\"bizParams\":{\"tenant_code\":\"neoflux\",\"merchant_user_id\":1234}}";

        // bizParams 走和线上一样的路径：存 Redis 时是字符串，回调前按原顺序解析
        JSONObject biz = JSONObject.parseObject("{\"tenant_code\":\"neoflux\",\"merchant_user_id\":1234}",
            Feature.OrderedField);
        byte[] body = ScanCallbackService.buildBody("merchant_bind", "t0123456789abcdef0123456789abcd",
            "3f9a1c0e7b2d4a6c8e", "张三", null, true, biz);

        assertArrayEquals(expectedBody.getBytes(StandardCharsets.UTF_8), body);
        assertEquals(212, body.length);
        assertEquals("8dc325d93a91d79858393ccfc58d63edddc4312615024805505b43a1d3885ab5",
            ScanCallbackService.sign(SECRET, "1798000000", "abcdef0123456789", body));
    }

    // ---------- 4.1 callbackUrl 白名单 ----------

    @Test
    void callbackUrlWhitelist() {
        String hosts = "pco.bleem.site";
        assertNull(ScanCallbackService.checkCallbackUrl("https://pco.bleem.site/api/wechat-admin/callback", hosts));
        assertNull(ScanCallbackService.checkCallbackUrl("https://PCO.bleem.site/cb", hosts));

        assertNotNull(ScanCallbackService.checkCallbackUrl("https://evil.example.com/cb", hosts));
        assertNotNull(ScanCallbackService.checkCallbackUrl("https://sub.pco.bleem.site/cb", hosts));
        assertNotNull(ScanCallbackService.checkCallbackUrl("http://pco.bleem.site/cb", hosts));
        // 用户信息里塞白名单域名，真正的主机是 evil.example.com
        assertNotNull(ScanCallbackService.checkCallbackUrl("https://pco.bleem.site@evil.example.com/cb", hosts));
        assertNotNull(ScanCallbackService.checkCallbackUrl("https://pco.bleem.site\\@evil.example.com/cb", hosts));

        // 白名单为空一律拒绝
        assertNotNull(ScanCallbackService.checkCallbackUrl("https://pco.bleem.site/cb", null));
        assertNotNull(ScanCallbackService.checkCallbackUrl("https://pco.bleem.site/cb", ""));
    }

    @Test
    void normalizeHosts() {
        assertEquals("pco.bleem.site,a.example.com",
            ScanCallbackService.normalizeHosts(" PCO.bleem.site ,\na.example.com，pco.bleem.site"));
        assertNull(ScanCallbackService.normalizeHosts("  "));
        try {
            ScanCallbackService.normalizeHosts("https://pco.bleem.site/");
            throw new AssertionError("应拒绝带协议的输入");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    // ---------- 4.2 响应处理与重试 ----------

    /** 记录收到的请求、验签，按 handler 给的状态码和响应体回 */
    private String startServer(int status, String response, AtomicInteger hits, List<String> badSignatures) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/cb", exchange -> {
            hits.incrementAndGet();
            byte[] body = readAll(exchange.getRequestBody());
            String ts = exchange.getRequestHeaders().getFirst("X-Timestamp");
            String nonce = exchange.getRequestHeaders().getFirst("X-Nonce");
            String sig = exchange.getRequestHeaders().getFirst("X-Signature");
            if (nonce == null || nonce.length() < 16
                || !ScanCallbackService.sign(SECRET, ts, nonce, body).equals(sig)) {
                badSignatures.add(sig);
            }
            byte[] out = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/cb";
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[1024];
        int n;
        while ((n = in.read(chunk)) != -1) {
            buf.write(chunk, 0, n);
        }
        return buf.toByteArray();
    }

    /** 假的落地动作：记下开通和发出的消息 */
    private static class FakeActions implements ScanCallbackService.Actions {
        final List<String> grants = new CopyOnWriteArrayList<>();
        final List<String> texts = new CopyOnWriteArrayList<>();
        final CountDownLatch sent = new CountDownLatch(1);

        final List<Boolean> grantDefaults = new CopyOnWriteArrayList<>();

        @Override
        public void grant(String userId, String clientCode, boolean asDefault) {
            grants.add(userId + ":" + clientCode);
            grantDefaults.add(asDefault);
        }

        @Override
        public void sendText(ScanCallbackService.Callback cb, String content) {
            texts.add(content);
            sent.countDown();
        }
    }

    private static JSONObject config(String url) {
        JSONObject c = new JSONObject(true);
        c.put("event", "merchant_bind");
        c.put("callbackUrl", url);
        c.put("bizParams", "{\"tenant_code\":\"neoflux\",\"merchant_user_id\":1234}");
        return c;
    }

    private static void dispatch(ScanCallbackService service, String url) {
        service.dispatch("wxappid", "o-openid", "tok", "3f9a1c0e7b2d4a6c8e", "张三", "", true, SECRET, config(url));
    }

    @Test
    void http500RetriesThreeTimesThenTellsScanner() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        List<String> bad = new CopyOnWriteArrayList<>();
        String url = startServer(500, "oops", hits, bad);
        FakeActions actions = new FakeActions();
        ScanCallbackService service = new ScanCallbackService(actions, new long[]{50, 50, 50});

        dispatch(service, url);

        assertTrue(actions.sent.await(5, TimeUnit.SECONDS), "全部失败后应给扫码人发提示");
        assertEquals(4, hits.get(), "首次 + 重试 3 次");
        assertEquals(1, actions.texts.size());
        assertEquals(ScanCallbackService.FAILURE_REPLY, actions.texts.get(0));
        assertTrue(actions.grants.isEmpty());
        assertTrue(bad.isEmpty(), "每次请求都要带合法签名");
        service.shutdown();
    }

    @Test
    void code400NoRetryAndReplySent() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        List<String> bad = new CopyOnWriteArrayList<>();
        String url = startServer(200,
            "{\"code\":400,\"data\":{\"reply\":\"❌ 该二维码已被其他微信使用，请联系服务商重新生成\"}}", hits, bad);
        FakeActions actions = new FakeActions();
        ScanCallbackService service = new ScanCallbackService(actions, new long[]{50, 50, 50});

        dispatch(service, url);

        assertTrue(actions.sent.await(5, TimeUnit.SECONDS));
        Thread.sleep(300); // 给可能的错误重试留时间
        assertEquals(1, hits.get(), "code=400 不重试");
        assertEquals("❌ 该二维码已被其他微信使用，请联系服务商重新生成", actions.texts.get(0));
        assertTrue(actions.grants.isEmpty(), "code=400 不开通");
        assertTrue(bad.isEmpty());
        service.shutdown();
    }

    @Test
    void code200GrantsAppAndSendsReply() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        List<String> bad = new CopyOnWriteArrayList<>();
        String reply = "✅ 已绑定「xx门店」<a href=\"#\" data-miniprogram-appid=\"wx62c3973df7065a2b\" "
            + "data-miniprogram-path=\"pages/clientEntry/clientEntry?client=app_pco\">进入小程序</a>";
        String url = startServer(200, new JSONObject(true).fluentPut("code", 200)
            .fluentPut("data", new JSONObject(true).fluentPut("reply", reply).fluentPut("grantClientCode", "app_pco"))
            .toJSONString(), hits, bad);
        FakeActions actions = new FakeActions();
        ScanCallbackService service = new ScanCallbackService(actions, new long[]{50, 50, 50});

        dispatch(service, url);

        assertTrue(actions.sent.await(5, TimeUnit.SECONDS));
        assertEquals(1, hits.get());
        assertEquals(1, actions.grants.size());
        assertEquals("3f9a1c0e7b2d4a6c8e:app_pco", actions.grants.get(0));
        assertEquals(false, actions.grantDefaults.get(0), "没带 grantAsDefault 不设默认");
        assertEquals(reply, actions.texts.get(0), "reply 原样发送");
        assertTrue(bad.isEmpty());
        service.shutdown();
    }

    @Test
    void code200ReplyCarriesLinkToken() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        List<String> bad = new CopyOnWriteArrayList<>();
        String reply = "✅ 已绑定<a href=\"#\" data-miniprogram-appid=\"wx62c3973df7065a2b\" "
            + "data-miniprogram-path=\"pages/clientEntry/clientEntry?client=app_pco&redirect=%2Fpackages%2Fpco\">进入小程序</a>";
        String url = startServer(200, new JSONObject(true).fluentPut("code", 200)
            .fluentPut("data", new JSONObject(true).fluentPut("reply", reply).fluentPut("grantClientCode", "app_pco"))
            .toJSONString(), hits, bad);
        FakeActions actions = new FakeActions() {
            @Override
            public String linkToken(String userId) {
                return userId + ".1767830400.sig";
            }
        };
        ScanCallbackService service = new ScanCallbackService(actions, new long[]{50, 50, 50});

        dispatch(service, url);

        assertTrue(actions.sent.await(5, TimeUnit.SECONDS));
        assertEquals(reply.replace("%2Fpco\"", "%2Fpco&linkToken=3f9a1c0e7b2d4a6c8e.1767830400.sig\""),
            actions.texts.get(0));
        service.shutdown();
    }

    @Test
    void grantAsDefaultOnlyWhenJsonTrue() throws Exception {
        Object[][] cases = {{true, true}, {"true", false}, {1, false}, {false, false}};
        for (Object[] c : cases) {
            AtomicInteger hits = new AtomicInteger();
            List<String> bad = new CopyOnWriteArrayList<>();
            String url = startServer(200, new JSONObject(true).fluentPut("code", 200)
                .fluentPut("data", new JSONObject(true).fluentPut("reply", "ok")
                    .fluentPut("grantClientCode", "app_pco").fluentPut("grantAsDefault", c[0]))
                .toJSONString(), hits, bad);
            FakeActions actions = new FakeActions();
            ScanCallbackService service = new ScanCallbackService(actions, new long[]{50, 50, 50});

            dispatch(service, url);

            assertTrue(actions.sent.await(5, TimeUnit.SECONDS));
            assertEquals(c[1], actions.grantDefaults.get(0), "grantAsDefault=" + c[0]);
            service.shutdown();
        }
    }

    @Test
    void appendLinkTokenOnlyTouchesPortalEntry() {
        String entry = "data-miniprogram-path=\"pages/clientEntry/clientEntry?client=app_pco&redirect=x\"";
        String other = "data-miniprogram-path=\"packages/pco/pages/launch/launch?a=1\"";
        String reply = "<a " + entry + ">一</a> <a " + other + ">二</a> <a " + entry + ">三</a>";

        String out = ScanCallbackService.appendLinkToken(reply, "T.1.s");

        String entryWithToken = entry.replace("redirect=x\"", "redirect=x&linkToken=T.1.s\"");
        assertEquals("<a " + entryWithToken + ">一</a> <a " + other + ">二</a> <a " + entryWithToken + ">三</a>", out);
        // 已经带了的不重复追加；没有 token、没有链接都原样
        assertEquals(out, ScanCallbackService.appendLinkToken(out, "T.1.s"));
        assertEquals(reply, ScanCallbackService.appendLinkToken(reply, null));
        assertEquals("纯文本 $1 \\", ScanCallbackService.appendLinkToken("纯文本 $1 \\", "T.1.s"));
    }

    @Test
    void code401AndHttp4xxNoRetryNoMessage() throws Exception {
        for (String[] c : new String[][]{{"200", "{\"code\":401,\"msg\":\"bad signature\"}"}, {"404", "nope"}}) {
            AtomicInteger hits = new AtomicInteger();
            String url = startServer(Integer.parseInt(c[0]), c[1], hits, new CopyOnWriteArrayList<>());
            FakeActions actions = new FakeActions();
            ScanCallbackService service = new ScanCallbackService(actions, new long[]{50, 50, 50});

            dispatch(service, url);
            Thread.sleep(500);

            assertEquals(1, hits.get(), "不重试：" + c[1]);
            assertTrue(actions.texts.isEmpty(), "不给扫码人发消息：" + c[1]);
            assertTrue(actions.grants.isEmpty());
            service.shutdown();
            server.stop(0);
        }
    }
}
