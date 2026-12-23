package site.bleem.wechat.modules.wx.manage;

import site.bleem.wechat.common.annotation.CurrentAccountId;
import java.util.Arrays;
import java.util.Map;

import site.bleem.wechat.modules.wx.service.MsgReplyRuleService;
import site.bleem.wechat.modules.wx.service.impl.MsgForwardServiceImpl;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import me.chanjar.weixin.mp.api.WxMpService;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import site.bleem.wechat.modules.wx.entity.MsgReplyRule;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.R;


/**
 * 自动回复规则
 *
 * @author niefy
 * @email niefy@qq.com
 * @date 2019-11-12 18:30:15
 */
@RestController
@RequestMapping("/manage/msgReplyRule")
@Api(tags = {"自动回复规则-管理后台"})
public class MsgReplyRuleManageController {
    @Autowired
    private site.bleem.wechat.modules.wx.service.WxAccountService wxAccountService;
    @Autowired
    private MsgReplyRuleService msgReplyRuleService;
    @Autowired
    private WxMpService wxMpService;

    /**
     * 列表
     */
    @GetMapping("/list")
    @RequiresPermissions("wx:msgreplyrule:list")
    @ApiOperation(value = "列表")
    public R list(@CurrentAccountId String accountId,@RequestParam Map<String, Object> params) {
        params.put("accountId",accountId);
        PageUtils page = msgReplyRuleService.queryPage(params);

        return R.ok().put(page);
    }


    /**
     * 信息
     */
    @GetMapping("/info/{ruleId}")
    @RequiresPermissions("wx:msgreplyrule:info")
    @ApiOperation(value = "详情")
    public R info(@PathVariable("ruleId") Integer ruleId) {
        MsgReplyRule msgReplyRule = msgReplyRuleService.getById(ruleId);

        return R.ok().put(msgReplyRule);
    }

    /**
     * 保存
     */
    @PostMapping("/save")
    @RequiresPermissions("wx:msgreplyrule:save")
    @ApiOperation(value = "保存")
    public R save(@RequestBody MsgReplyRule msgReplyRule) {
        checkForwardTarget(msgReplyRule);
        normalizeAccount(msgReplyRule);
        msgReplyRuleService.save(msgReplyRule);

        return R.ok();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @RequiresPermissions("wx:msgreplyrule:update")
    @ApiOperation(value = "修改")
    public R update(@RequestBody MsgReplyRule msgReplyRule) {
        checkForwardTarget(msgReplyRule);
        normalizeAccount(msgReplyRule);
        msgReplyRuleService.updateById(msgReplyRule);

        return R.ok();
    }

    /**
     * 规则的公众号归属以 account_id 为准，appid 跟着同步。两个都空是通用规则（现有规则都是）。
     * 旧页面只传 appid 时换成 account_id
     */
    private void normalizeAccount(MsgReplyRule rule) {
        if (org.springframework.util.StringUtils.hasText(rule.getAccountId())) {
            String appid = wxAccountService.appidOf(rule.getAccountId());
            if (appid == null) {
                throw new site.bleem.wechat.common.exception.RRException("公众号不存在");
            }
            rule.setAppid(appid);
        } else if (org.springframework.util.StringUtils.hasText(rule.getAppid())) {
            rule.setAccountId(wxAccountService.accountIdOf(rule.getAppid()));
        } else {
            rule.setAppid(null);
            rule.setAccountId(null);
        }
    }

    private void checkForwardTarget(MsgReplyRule msgReplyRule) {
        if (MsgReplyRule.REPLY_TYPE_FORWARD.equals(msgReplyRule.getReplyType())) {
            msgReplyRule.setReplyContent(msgReplyRule.getReplyContent().trim());
            MsgForwardServiceImpl.validateTargetUrl(msgReplyRule.getReplyContent());
        }
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @RequiresPermissions("wx:msgreplyrule:delete")
    @ApiOperation(value = "删除")
    public R delete(@RequestBody Integer[] ruleIds) {
        msgReplyRuleService.removeByIds(Arrays.asList(ruleIds));

        return R.ok();
    }

}
