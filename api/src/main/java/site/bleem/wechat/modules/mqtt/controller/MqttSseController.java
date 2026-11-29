package site.bleem.wechat.modules.mqtt.controller;

import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import site.bleem.wechat.modules.mqtt.service.MqttSseService;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * MQTT 消息的 SSE 推送端点。方案见 .docs/mqtt-message-queue.md §8。
 *
 * 路径不在 /manage/** 下（ShiroConfig 这里是 anon），因为 EventSource 不支持
 * 自定义 header 带不了登录态。用一次性 ticket（/manage/mqtt/sseTicket 签发，
 * 需登录）代替，ticket 用一次就从 Redis 删除。
 */
@RestController
@RequestMapping("/mqtt")
@Api(tags = {"MQTT 消息队列-SSE"})
public class MqttSseController {

    private final MqttSseService sseService;

    public MqttSseController(MqttSseService sseService) {
        this.sseService = sseService;
    }

    /**
     * 返回类型必须直接是 SseEmitter：Spring MVC 按方法声明的返回类型选处理器，
     * 声明成 Object 会被当成普通 JSON 响应体序列化，建立不起 SSE 流。
     * 所以鉴权失败时直接写 response 而不是返回别的类型。
     */
    @GetMapping("/sse")
    @ApiOperation(value = "消息流（SSE），需先用 /manage/mqtt/sseTicket 换 ticket")
    public SseEmitter sse(@RequestParam String ticket, HttpServletResponse response) throws IOException {
        if (!sseService.consumeTicket(ticket)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "invalid or expired ticket");
            return null;
        }
        return sseService.register();
    }
}
