package site.bleem.wechat.modules.wx.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.Query;
import lombok.RequiredArgsConstructor;
import me.chanjar.weixin.common.api.WxConsts;
import site.bleem.wechat.modules.wx.dao.WxMsgMapper;
import site.bleem.wechat.modules.wx.entity.WxMsg;
import site.bleem.wechat.modules.wx.service.MediaStoreService;
import site.bleem.wechat.modules.wx.service.WxMsgService;
import site.bleem.wechat.modules.wx.service.WxMsgSessionService;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.List;
import java.util.Map;


@Service("wxMsgService")
@RequiredArgsConstructor
public class WxMsgServiceImpl extends ServiceImpl<WxMsgMapper, WxMsg> implements WxMsgService {

    private final WxMsgSessionService wxMsgSessionService;
    private final MediaStoreService mediaStoreService;
    private final site.bleem.wechat.modules.wx.service.WxAccountService wxAccountService;
    private final site.bleem.wechat.modules.wx.service.WxUserService wxUserService;

    @Override
    public PageUtils queryPage(Map<String, Object> params) {
        String msgTypes = (String)params.get("msgTypes");
        String startTime = (String)params.get("startTime");
        String userId = (String)params.get("userId");
        String accountId = (String) params.get("accountId");
        IPage<WxMsg> page = this.page(
                new Query<WxMsg>().getPage(params),
                new QueryWrapper<WxMsg>()
                        .eq(StringUtils.hasText(accountId), "account_id", accountId)
                        .in(StringUtils.hasText(msgTypes),"msg_type", Arrays.asList(msgTypes.split(",")))
                        .eq(StringUtils.hasText(userId),"user_id",userId)
                        .ge(StringUtils.hasText(startTime),"create_time",startTime)
        );

        return new PageUtils(page);
    }

    /**
     * 记录msg，异步入库
     * @param msg
     */
    @Override
    @Async
    public void addWxMsg(WxMsg msg) {
        this.addWxMsgSync(msg);
    }

    @Override
    public void addWxMsgSync(WxMsg msg) {
        // 所有 wx_msg 写入都经过这里：消息来源（微信推送、客服回复、MQTT 转发）只知道 appid/openid，
        // 业务查询按 account_id/user_id，在这一处补齐
        if (!StringUtils.hasText(msg.getAccountId())) {
            msg.setAccountId(wxAccountService.accountIdOf(msg.getAppid()));
        }
        if (!StringUtils.hasText(msg.getUserId())) {
            msg.setUserId(wxUserService.ensureUserId(msg.getAppid(), msg.getOpenid()));
        }
        this.baseMapper.insert(msg);
        // 派生会话状态，异常已在内部吞掉
        wxMsgSessionService.onMsgSaved(msg);
        tryTransferMedia(msg);
    }

    @Override
    public List<WxMsg> listTimeline(String accountId, String userId, Long beforeId, int limit) {
        return this.list(new QueryWrapper<WxMsg>()
                .eq("account_id", accountId)
                .eq("user_id", userId)
                .notIn("msg_type", WxMsgSessionService.HIDDEN_MSG_TYPES)
                .lt(beforeId != null, "id", beforeId)
                .orderByDesc("id")
                .last("LIMIT " + limit));
    }

    /**
     * 入站图片、语音、视频转存到对象存储
     *
     * mediaId 三天过期，过期后这几类消息在微信侧都没有可用的长期地址：
     * 图片的 picUrl 有防盗链（浏览器带 Referer 去取只会拿到占位图），
     * 语音和视频连地址都没有，而语音识别文字又是空的（见 docs/fan-messaging.md）。
     * 不转存这些消息就彻底不可恢复，所以必须存。
     */
    private void tryTransferMedia(WxMsg msg) {
        if (msg.getInOut() != WxMsg.WxMsgInOut.IN || msg.getDetail() == null) {
            return;
        }
        String msgType = msg.getMsgType();
        boolean isImage = WxConsts.XmlMsgType.IMAGE.equals(msgType);
        boolean isVoice = WxConsts.XmlMsgType.VOICE.equals(msgType);
        // 小视频和视频在下载接口上没有区别，都走 video_url
        boolean isVideo = WxConsts.XmlMsgType.VIDEO.equals(msgType)
                || WxConsts.XmlMsgType.SHORTVIDEO.equals(msgType);
        if (!isImage && !isVoice && !isVideo) {
            return;
        }
        String mediaId = msg.getDetail().getString("mediaId");
        if (!StringUtils.hasText(mediaId)) {
            return;
        }
        // 语音用微信给的 format（amr），视频固定 mp4，都比下载响应头推断可靠
        String preferExt = isVoice ? msg.getDetail().getString("format") : (isVideo ? "mp4" : null);
        mediaStoreService.transferInboundMediaAsync(msg.getId(), msg.getAppid(), mediaId, preferExt);
    }
}