package site.bleem.wechat.modules.wx.manage;

import site.bleem.wechat.common.annotation.CurrentAccountId;
import java.util.Arrays;
import java.util.Map;

import site.bleem.wechat.modules.wx.entity.MsgTemplate;
import site.bleem.wechat.modules.wx.form.TemplateMsgBatchForm;

import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import me.chanjar.weixin.mp.api.WxMpService;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import me.chanjar.weixin.common.error.WxErrorException;

import site.bleem.wechat.modules.wx.service.MsgTemplateService;
import site.bleem.wechat.modules.wx.service.TemplateMsgService;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.R;


/**
 * 消息模板
 *
 * @author niefy
 * @email niefy@qq.com
 * @date 2019-11-12 18:30:15
 */
@RestController
@RequestMapping("/manage/msgTemplate")
@Api(tags = {"消息模板-管理后台","模板消息的模板"})
public class MsgTemplateManageController {
    @Autowired
    private MsgTemplateService msgTemplateService;
    @Autowired
    private TemplateMsgService templateMsgService;
    @Autowired
    private WxMpService wxMpService;
    @Autowired
    private site.bleem.wechat.modules.wx.service.WxAccountService wxAccountService;

    private static boolean owned(MsgTemplate t, String accountId) {
        return t != null && accountId != null && accountId.equals(t.getAccountId());
    }

    /**
     * 列表
     */
    @GetMapping("/list")
    @RequiresPermissions("wx:msgtemplate:list")
    @ApiOperation(value = "列表")
    public R list(@CurrentAccountId String accountId,@RequestParam Map<String, Object> params) {
        params.remove("appid");
        params.put("accountId",accountId);
        PageUtils page = msgTemplateService.queryPage(params);

        return R.ok().put(page);
    }


    /**
     * 信息
     */
    @GetMapping("/info/{id}")
    @RequiresPermissions("wx:msgtemplate:info")
    @ApiOperation(value = "详情-通过ID")
    public R info(@CurrentAccountId String accountId, @PathVariable("id") Long id) {
        MsgTemplate msgTemplate = msgTemplateService.getById(id);

        return R.ok().put(owned(msgTemplate, accountId) ? msgTemplate : null);
    }
    /**
     * 信息
     */
    @GetMapping("/getByName")
    @RequiresPermissions("wx:msgtemplate:info")
    @ApiOperation(value = "详情-通过名称")
    public R getByName(@CurrentAccountId String accountId, String name){
        MsgTemplate msgTemplate = msgTemplateService.selectByName(accountId, name);

        return R.ok().put(msgTemplate);
    }

    /**
     * 保存
     */
    @PostMapping("/save")
    @RequiresPermissions("wx:msgtemplate:save")
    @ApiOperation(value = "保存")
    public R save(@CurrentAccountId String accountId, @RequestBody MsgTemplate msgTemplate) {
        // 归属取当前公众号，不信请求体
        msgTemplate.setId(null);
        msgTemplate.setAccountId(accountId);
        msgTemplate.setAppid(wxAccountService.appidOf(accountId));
        msgTemplateService.save(msgTemplate);

        return R.ok();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @RequiresPermissions("wx:msgtemplate:update")
    @ApiOperation(value = "修改")
    public R update(@CurrentAccountId String accountId, @RequestBody MsgTemplate msgTemplate) {
        MsgTemplate existing = msgTemplate.getId() == null ? null : msgTemplateService.getById(msgTemplate.getId());
        if (!owned(existing, accountId)) {
            return R.error("模板不存在");
        }
        msgTemplate.setAccountId(existing.getAccountId());
        msgTemplate.setAppid(existing.getAppid());
        msgTemplateService.updateById(msgTemplate);

        return R.ok();
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @RequiresPermissions("wx:msgtemplate:delete")
    @ApiOperation(value = "删除")
    public R delete(@CurrentAccountId String accountId, @RequestBody String[] ids) {
        msgTemplateService.remove(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<MsgTemplate>()
                .eq("account_id", accountId).in("id", Arrays.asList(ids)));

        return R.ok();
    }

    /**
     * 同步公众号模板
     */
    @PostMapping("/syncWxTemplate")
    @RequiresPermissions("wx:msgtemplate:save")
    @ApiOperation(value = "同步公众号模板")
    public R syncWxTemplate(@CurrentAccountId String accountId) throws WxErrorException {
        // 从微信拉模板，微信接口只认 appid
        this.wxMpService.switchoverTo(wxAccountService.appidOf(accountId));
        msgTemplateService.syncWxTemplate(accountId, wxMpService.getTemplateMsgService().getAllPrivateTemplate());
        return R.ok();
    }

    /**
     * 批量向用户发送模板消息
     * 通过用户筛选条件（一般使用标签筛选），将消息发送给数据库中所有符合筛选条件的用户
     */
    @PostMapping("/sendMsgBatch")
    @RequiresPermissions("wx:msgtemplate:save")
    @ApiOperation(value = "批量向用户发送模板消息",notes = "将消息发送给数据库中所有符合筛选条件的用户")
    public R sendMsgBatch(@CurrentAccountId String accountId,@RequestBody TemplateMsgBatchForm form) {
        templateMsgService.sendMsgBatch(form, accountId);
        return R.ok();
    }


}
