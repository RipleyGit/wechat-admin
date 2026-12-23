package site.bleem.wechat.modules.wx.service;

import site.bleem.wechat.modules.wx.form.TemplateMsgBatchForm;
import me.chanjar.weixin.mp.bean.template.WxMpTemplateMessage;

public interface TemplateMsgService {
    /**
     * 发送微信模版消息
     */
    void sendTemplateMsg(WxMpTemplateMessage msg,String appid);

    /**
     * 批量消息发送
     * @param form
     * @param accountId 公众号 account_id，按它筛粉丝
     */
    void sendMsgBatch(TemplateMsgBatchForm form,String accountId);
}
