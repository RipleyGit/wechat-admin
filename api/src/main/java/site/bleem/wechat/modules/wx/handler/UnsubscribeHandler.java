package site.bleem.wechat.modules.wx.handler;

import java.util.Map;

import me.chanjar.weixin.mp.util.WxMpConfigStorageHolder;
import site.bleem.wechat.modules.wx.service.WxAccountEventPublisher;
import site.bleem.wechat.modules.wx.service.WxUserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import me.chanjar.weixin.common.session.WxSessionManager;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.mp.bean.message.WxMpXmlMessage;
import me.chanjar.weixin.mp.bean.message.WxMpXmlOutMessage;

/**
 * 取消关注：标记粉丝未关注，并把事件发布到 MQTT（wx-account/unsubscribe），
 * 需要处理退订的业务系统订阅该 topic，见 {@link WxAccountEventPublisher}。
 *
 * @author Binary Wang
 */
@Component
public class UnsubscribeHandler extends AbstractHandler {
    @Autowired
    WxUserService userService;
    @Autowired
    WxAccountEventPublisher eventPublisher;

    @Override
    public WxMpXmlOutMessage handle(WxMpXmlMessage wxMessage,
                                    Map<String, Object> context, WxMpService wxMpService,
                                    WxSessionManager sessionManager) {
        String openid = wxMessage.getFromUser();
        this.logger.info("取消关注用户 OPENID: " + openid);
        userService.unsubscribe(openid);
        // appid 是当前线程变量，要在这里取好再交给后台线程
        eventPublisher.publishUnsubscribe(WxMpConfigStorageHolder.get(), openid, wxMessage.getCreateTime());
        return null;
    }

}
