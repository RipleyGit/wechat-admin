package site.bleem.wechat.modules.wx.handler;

import java.util.Date;
import java.util.Map;

import site.bleem.wechat.common.utils.Json;

import site.bleem.wechat.modules.wx.entity.WxMsg;
import site.bleem.wechat.modules.wx.service.WindowNoticeService;
import site.bleem.wechat.modules.wx.service.WxMsgService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import me.chanjar.weixin.common.api.WxConsts;
import me.chanjar.weixin.common.session.WxSessionManager;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.mp.bean.message.WxMpXmlMessage;
import me.chanjar.weixin.mp.bean.message.WxMpXmlOutMessage;
import me.chanjar.weixin.mp.util.WxMpConfigStorageHolder;

/**
 * @author Binary Wang
 */
@Component
public class LogHandler extends AbstractHandler {
    @Autowired
    WxMsgService wxMsgService;

    @Autowired
    WindowNoticeService windowNoticeService;

    @Override
    public WxMpXmlOutMessage handle(WxMpXmlMessage wxMessage,
                                    Map<String, Object> context, WxMpService wxMpService,
                                    WxSessionManager sessionManager) {
        try {
            this.logger.debug("\n接收到请求消息，内容：{}", Json.toJsonString(wxMessage));

            // 必须排在入库之前：onInbound 要靠 wx_msg_session 里"上一条"互动时间判断窗口是否重开，
            // 入库是异步的，一旦先提交就可能先写进去，窗口重开就判不出来了。
            // 只有粉丝主动发来的消息算重开，event（关注、菜单、扫码）不算。
            if (!WxConsts.XmlMsgType.EVENT.equals(wxMessage.getMsgType())) {
                Long createTime = wxMessage.getCreateTime();
                Date msgTime = createTime == null ? new Date() : new Date(createTime * 1000);
                windowNoticeService.onInbound(WxMpConfigStorageHolder.get(), wxMessage.getFromUser(), msgTime);
            }

            wxMsgService.addWxMsg(new WxMsg(wxMessage));
        } catch (Exception e) {
            this.logger.error("记录消息异常",e);
        }

        return null;
    }

}
