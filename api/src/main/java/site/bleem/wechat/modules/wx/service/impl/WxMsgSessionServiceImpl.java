package site.bleem.wechat.modules.wx.service.impl;

import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import me.chanjar.weixin.common.api.WxConsts;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import site.bleem.wechat.modules.wx.dao.WxMsgReadMapper;
import site.bleem.wechat.modules.wx.dao.WxMsgSessionMapper;
import site.bleem.wechat.modules.wx.dto.WxMsgSessionView;
import site.bleem.wechat.modules.wx.entity.WxMsg;
import site.bleem.wechat.modules.wx.entity.WxMsgSession;
import site.bleem.wechat.modules.wx.service.WxMsgSessionService;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service("wxMsgSessionService")
@RequiredArgsConstructor
@Slf4j
public class WxMsgSessionServiceImpl extends ServiceImpl<WxMsgSessionMapper, WxMsgSession>
        implements WxMsgSessionService {

    /** 摘要列是 varchar(120)，留点余量 */
    private static final int SUMMARY_MAX_LENGTH = 100;

    /**
     * 会重置微信 48h 客服消息窗口的事件。用户发消息、关注、扫码、点菜单都算。
     * <p>
     * 微信主动推送的事件不都算互动：LOCATION（用户上报地理位置）不计入窗口，
     * 模板消息下发结果（template_send_job_finish）、客服会话状态（kf_*）也不算。
     * 以前这里对所有入站消息一律刷新，结果 LOCATION 把窗口无限续期：页面显示
     * "可回复、还剩 31 小时"，真正发送时微信返回 45015（12-08 实际发生过）。
     */
    private static final Set<String> WINDOW_RESET_EVENTS = new HashSet<>(Arrays.asList(
            "subscribe", "scan", "click", "view",
            "scancode_push", "scancode_waitmsg",
            "pic_sysphoto", "pic_photo_or_album", "pic_weixin",
            "location_select", "user_enter_tempsession"));

    private final WxMsgReadMapper wxMsgReadMapper;

    @Override
    public void onMsgSaved(WxMsg msg) {
        // account_id/user_id 由 WxMsgServiceImpl.addWxMsgSync 入库前补齐。唯一键是 (account_id, user_id)，
        // 任一为空时 MySQL 不判重，会插出重复会话，所以补不齐就不写（公众号或粉丝在本地不存在）
        if (msg == null || !StringUtils.hasText(msg.getAccountId()) || !StringUtils.hasText(msg.getUserId())) {
            if (msg != null) {
                log.warn("会话状态跳过：缺 account_id/user_id, appid={}, openid={}", msg.getAppid(), msg.getOpenid());
            }
            return;
        }
        try {
            // 只有真正的互动才重置 48h 窗口，见 WINDOW_RESET_EVENTS
            if (msg.getInOut() == WxMsg.WxMsgInOut.IN && resetsWindow(msg)) {
                this.baseMapper.upsertLastInTime(msg.getAccountId(),
                        msg.getOpenid(), msg.getUserId(), msg.getCreateTime());
            }
            // 噪音类型不进会话列表：只有 event 的粉丝不该出现，
            // transfer_customer_service 也不该覆盖粉丝真实消息的摘要
            if (!HIDDEN_MSG_TYPES.contains(msg.getMsgType())) {
                this.baseMapper.upsertLastMsg(msg.getAccountId(),
                        msg.getOpenid(), msg.getUserId(), msg.getCreateTime(), buildSummary(msg));
            }
        } catch (Exception e) {
            // 会话状态是派生数据，更新失败不能影响消息本身入库
            log.error("更新私信会话状态失败, appid={}, openid={}", msg.getAppid(), msg.getOpenid(), e);
        }
    }

    /**
     * 是否重置 48h 窗口：非事件消息（文字、图片、语音等）一定是用户发的，算；
     * 事件只在白名单里算。
     */
    static boolean resetsWindow(WxMsg msg) {
        if (!WxConsts.XmlMsgType.EVENT.equals(msg.getMsgType())) {
            return true;
        }
        String event = msg.getDetail() == null ? null : msg.getDetail().getString("event");
        return event != null && WINDOW_RESET_EVENTS.contains(event.toLowerCase(Locale.ROOT));
    }

    @Override
    public List<WxMsgSessionView> listSessions(String accountId, Long operatorId, String keyword, int offset, int limit) {
        return this.baseMapper.selectSessionViews(accountId, operatorId, keyword, offset, limit);
    }

    @Override
    public long countSessions(String accountId, String keyword) {
        return this.baseMapper.countSessions(accountId, keyword);
    }

    @Override
    public int countUnreadSessions(String accountId, Long operatorId) {
        return this.baseMapper.countUnreadSessions(accountId, operatorId);
    }

    @Override
    public void markRead(site.bleem.wechat.modules.wx.entity.WxUser fan, Long operatorId, Long lastReadMsgId) {
        wxMsgReadMapper.upsertLastReadMsgId(fan.getAccountId(),
                fan.getOpenid(), fan.getUserId(), operatorId, lastReadMsgId);
    }

    @Override
    public WxMsgSession getSession(String accountId, String userId) {
        if (!StringUtils.hasText(accountId) || !StringUtils.hasText(userId)) {
            return null;
        }
        return this.getOne(new QueryWrapper<WxMsgSession>()
                .eq("account_id", accountId)
                .eq("user_id", userId), false);
    }

    /**
     * 列表里那一行灰字。非文本消息给个类型占位符
     */
    private String buildSummary(WxMsg msg) {
        String msgType = msg.getMsgType();
        JSONObject detail = msg.getDetail();
        String text = null;
        if (WxConsts.XmlMsgType.TEXT.equals(msgType)) {
            text = detail == null ? null : detail.getString("content");
        } else if (WxConsts.XmlMsgType.IMAGE.equals(msgType)) {
            text = "[图片]";
        } else if (WxConsts.XmlMsgType.VOICE.equals(msgType)) {
            // 开了语音识别就直接显示文字，否则只能给占位符
            String recognition = detail == null ? null : detail.getString("recognition");
            text = StringUtils.hasText(recognition) ? "[语音] " + recognition : "[语音]";
        } else if (WxConsts.XmlMsgType.VIDEO.equals(msgType) || WxConsts.XmlMsgType.SHORTVIDEO.equals(msgType)) {
            text = "[视频]";
        } else if (WxConsts.XmlMsgType.LOCATION.equals(msgType)) {
            String label = detail == null ? null : detail.getString("label");
            text = StringUtils.hasText(label) ? "[位置] " + label : "[位置]";
        } else if (WxConsts.XmlMsgType.LINK.equals(msgType)) {
            String title = detail == null ? null : detail.getString("title");
            text = StringUtils.hasText(title) ? "[链接] " + title : "[链接]";
        } else if (WxConsts.KefuMsgType.NEWS.equals(msgType) || WxConsts.KefuMsgType.MPNEWS.equals(msgType)) {
            text = "[图文]";
        } else if (WxConsts.KefuMsgType.MUSIC.equals(msgType)) {
            text = "[音乐]";
        } else if (WxConsts.KefuMsgType.WXCARD.equals(msgType)) {
            text = "[卡券]";
        } else if (WxConsts.KefuMsgType.MINIPROGRAMPAGE.equals(msgType)) {
            text = "[小程序]";
        } else if (WxConsts.KefuMsgType.MSGMENU.equals(msgType)) {
            text = "[菜单]";
        }
        if (!StringUtils.hasText(text)) {
            text = "[" + msgType + "]";
        }
        // 换行在列表里会撑高行高
        text = text.replaceAll("\\s+", " ").trim();
        return text.length() > SUMMARY_MAX_LENGTH ? text.substring(0, SUMMARY_MAX_LENGTH) : text;
    }
}
