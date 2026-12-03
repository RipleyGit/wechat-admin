package site.bleem.wechat.modules.wx.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

import java.net.InetSocketAddress;
import java.net.Proxy;

/**
 * 调微信 API 的出站代理
 *
 * 后端部署在家里 NAS，出口是动态 IP，进不了公众号「IP 白名单」（报 40164）。
 * 配上后，调 api.weixin.qq.com 的请求经 ZeroTier 走跳板机上的 tinyproxy，
 * 出口固定为跳板机公网 IP。代理配置见 api/deploy/tinyproxy.conf。
 *
 * 不配 host 就是直连，本地开发不受影响。
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "wx.http-proxy")
public class WxHttpProxyProperties {
    /** 代理地址，如跳板机的 ZeroTier IP。留空表示直连 */
    private String host;
    private int port = 8888;

    public boolean isEnabled() {
        return StringUtils.hasText(host) && port > 0;
    }

    /** 给 HttpURLConnection / RestTemplate 用；未启用时返回 {@link Proxy#NO_PROXY} */
    public Proxy toProxy() {
        return isEnabled() ? new Proxy(Proxy.Type.HTTP, new InetSocketAddress(host, port)) : Proxy.NO_PROXY;
    }
}
