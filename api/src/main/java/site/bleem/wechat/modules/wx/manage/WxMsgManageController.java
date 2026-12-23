package site.bleem.wechat.modules.wx.manage;

import site.bleem.wechat.common.annotation.CurrentAccountId;
import site.bleem.wechat.modules.wx.entity.WxUser;
import me.chanjar.weixin.common.api.WxConsts;
import me.chanjar.weixin.mp.api.WxMpService;
import site.bleem.wechat.common.exception.RRException;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.sys.controller.AbstractController;
import site.bleem.wechat.modules.wx.dto.PageSizeConstant;
import site.bleem.wechat.modules.wx.dto.WxMsgSessionView;
import site.bleem.wechat.modules.wx.entity.WxMsg;
import site.bleem.wechat.modules.wx.form.WxMsgReadForm;
import site.bleem.wechat.modules.wx.form.WxMsgReplyForm;
import site.bleem.wechat.modules.wx.service.FanMessageService;
import site.bleem.wechat.modules.wx.service.MsgReplyService;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.modules.wx.service.WxMsgService;
import site.bleem.wechat.modules.wx.service.WxMsgSessionService;
import site.bleem.wechat.modules.wx.service.WxUserService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;


/**
 * 微信消息
 *
 * @author niefy
 * @date 2020-05-14 17:28:34
 */
@RestController
@RequestMapping("/manage/wxMsg")
@Api(tags = {"公众号消息记录-管理后台"})
public class WxMsgManageController extends AbstractController {
    @Autowired
    private WxMsgService wxMsgService;
    @Autowired
    private MsgReplyService msgReplyService;
    @Autowired
    private WxMsgSessionService wxMsgSessionService;
    @Autowired
    private FanMessageService fanMessageService;
    @Autowired
    private WxMpService wxMpService;
    @Autowired
    private WxUserService wxUserService;
    @Autowired
    private WxAccountService wxAccountService;

    /**
     * 列表
     */
    @GetMapping("/list")
    @RequiresPermissions("wx:wxmsg:list")
    @ApiOperation(value = "列表")
    public R list(@CurrentAccountId String accountId,@RequestParam Map<String, Object> params){
        params.put("accountId",accountId);
        PageUtils page = wxMsgService.queryPage(params);

        return R.ok().put(page);
    }


    /**
     * 信息
     */
    @GetMapping("/info/{id}")
    @RequiresPermissions("wx:wxmsg:info")
    @ApiOperation(value = "详情")
    public R info(@CurrentAccountId String accountId,@PathVariable("id") Long id){
		WxMsg wxMsg = wxMsgService.getById(id);

        return R.ok().put(wxMsg != null && accountId.equals(wxMsg.getAccountId()) ? wxMsg : null);
    }

    /**
     * 回复
     */
    @PostMapping("/reply")
    @RequiresPermissions("wx:wxmsg:save")
    @ApiOperation(value = "回复")
    public R reply(@CurrentAccountId String accountId,@RequestBody WxMsgReplyForm form){
        WxUser fan = wxUserService.requireFan(accountId, form.getUserId(), form.getOpenid());
        // 原来漏了这行：WxMpConfigStorageHolder 是 ThreadLocal，Tomcat 复用线程，
        // 不切换就会用上一个请求残留的公众号配置发消息
        wxMpService.switchoverTo(wxAccountService.appidOf(fan.getAccountId()));
        msgReplyService.reply(fan.getOpenid(),form.getReplyType(),form.getReplyContent());
        return R.ok();
    }

    /**
     * 会话列表
     */
    @GetMapping("/sessions")
    @RequiresPermissions("wx:wxmsg:list")
    @ApiOperation(value = "私信会话列表")
    public R sessions(@CurrentAccountId String accountId,
                     @RequestParam(required = false) String keyword,
                     @RequestParam(defaultValue = "1") int page) {
        Long userId = getUserId();
        int limit = PageSizeConstant.PAGE_SIZE_MEDIUM;
        int offset = Math.max(page - 1, 0) * limit;
        List<WxMsgSessionView> list = wxMsgSessionService.listSessions(accountId, userId, keyword, offset, limit);
        long total = wxMsgSessionService.countSessions(accountId, keyword);
        Map<String, Object> data = new HashMap<>();
        data.put("list", list);
        data.put("total", total);
        data.put("pageSize", limit);
        return R.ok().put(data);
    }

    /**
     * 单会话消息时间线
     */
    @GetMapping("/timeline")
    @RequiresPermissions("wx:wxmsg:list")
    @ApiOperation(value = "私信消息时间线")
    public R timeline(@CurrentAccountId String accountId,
                     @RequestParam(required = false) String userId,
                     @RequestParam(required = false) String openid,
                     @RequestParam(required = false) Long beforeId) {
        WxUser fan = wxUserService.requireFan(accountId, userId, openid);
        int limit = PageSizeConstant.PAGE_SIZE_MEDIUM;
        List<WxMsg> list = wxMsgService.listTimeline(accountId, fan.getUserId(), beforeId, limit);
        // 查询是按 id 倒序取的，翻页游标要在这一页的最老一条上
        Long nextCursor = list.size() < limit ? null : list.get(list.size() - 1).getId();
        Collections.reverse(list);
        Map<String, Object> data = new HashMap<>();
        data.put("list", list);
        data.put("nextCursor", nextCursor);
        data.put("remainingWindowMillis", fanMessageService.remainingWindowMillis(accountId, fan.getUserId()));
        return R.ok().put(data);
    }

    /**
     * 标记已读
     */
    @PostMapping("/read")
    @RequiresPermissions("wx:wxmsg:list")
    @ApiOperation(value = "标记私信已读")
    public R read(@CurrentAccountId String accountId, @RequestBody WxMsgReadForm form) {
        form.validate();
        WxUser fan = wxUserService.requireFan(accountId, form.getUserId(), form.getOpenid());
        wxMsgSessionService.markRead(fan, getUserId(), form.getLastReadMsgId());
        return R.ok();
    }

    /**
     * 未读会话数，全局红点用
     */
    @GetMapping("/unread-count")
    @RequiresPermissions("wx:wxmsg:list")
    @ApiOperation(value = "未读私信会话数")
    public R unreadCount(@CurrentAccountId String accountId) {
        return R.ok().put(Collections.singletonMap("count",
            wxMsgSessionService.countUnreadSessions(accountId, getUserId())));
    }

    /**
     * 发私信
     *
     * 用 multipart 而不是 JSON：图片要直传，分成两个接口的话前端要判断两次
     */
    @PostMapping("/send")
    @RequiresPermissions("wx:wxmsg:save")
    @ApiOperation(value = "发送私信")
    public R send(@CurrentAccountId String accountId,
                  @RequestParam(required = false) String userId,
                  @RequestParam(required = false) String openid,
                  @RequestParam(defaultValue = "text") String msgType,
                  @RequestParam(required = false) String content,
                  @RequestParam(required = false) MultipartFile file) {
        WxUser fan = wxUserService.requireFan(accountId, userId, openid);
        if (WxConsts.KefuMsgType.IMAGE.equals(msgType)) {
            fanMessageService.sendImage(fan, file);
        } else if (WxConsts.KefuMsgType.TEXT.equals(msgType)) {
            fanMessageService.sendText(fan, content);
        } else {
            throw new RRException("不支持的消息类型：" + msgType);
        }
        return R.ok();
    }

    /**
     * 48h 窗口外的触达，预留位
     *
     * 唯一合规手段是模板消息，但它要后台报备、字段固定、发出去是服务通知而不是对话气泡，
     * 当不了聊天用。一期只占位，详见 docs/fan-messaging.md
     */
    @PostMapping("/reach")
    @RequiresPermissions("wx:wxmsg:save")
    @ApiOperation(value = "窗口外触达（未启用）")
    public R reach(@CurrentAccountId String accountId,
                   @RequestParam(required = false) String userId,
                   @RequestParam(required = false) String openid) {
        return R.error("窗口外触达尚未启用");
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @RequiresPermissions("wx:wxmsg:delete")
    @ApiOperation(value = "删除")
    public R delete(@CurrentAccountId String accountId,@RequestBody Long[] ids){
        // 只删当前公众号的消息，别的公众号的 id 混进来不生效
		wxMsgService.remove(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<WxMsg>()
                .eq("account_id", accountId).in("id", Arrays.asList(ids)));

        return R.ok();
    }

}
