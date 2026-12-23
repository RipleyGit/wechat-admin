package site.bleem.wechat.modules.wx.manage;

import site.bleem.wechat.common.annotation.CurrentAccountId;
import java.util.Arrays;
import java.util.Map;

import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import me.chanjar.weixin.mp.api.WxMpService;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import site.bleem.wechat.modules.wx.entity.TemplateMsgLog;
import site.bleem.wechat.modules.wx.service.TemplateMsgLogService;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.R;


/**
 * 模版消息发送记录
 *
 * @author niefy
 * @email niefy@qq.com
 * @date 2019-11-12 18:30:15
 */
@RestController
@RequestMapping("/manage/templateMsgLog")
@Api(tags = {"模板消息发送记录-管理后台"})
public class TemplateMsgLogManageController {
    @Autowired
    private TemplateMsgLogService templateMsgLogService;
    @Autowired
    private WxMpService wxMpService;
    @Autowired
    private site.bleem.wechat.modules.wx.service.WxAccountService wxAccountService;

    private static boolean owned(TemplateMsgLog log, String accountId) {
        return log != null && accountId != null && accountId.equals(log.getAccountId());
    }

    /**
     * 列表
     */
    @GetMapping("/list")
    @RequiresPermissions("wx:templatemsglog:list")
    @ApiOperation(value = "列表")
    public R list(@CurrentAccountId String accountId,@RequestParam Map<String, Object> params) {
        params.remove("appid");
        params.put("accountId",accountId);
        PageUtils page = templateMsgLogService.queryPage(params);

        return R.ok().put(page);
    }


    /**
     * 信息
     */
    @GetMapping("/info/{logId}")
    @RequiresPermissions("wx:templatemsglog:info")
    @ApiOperation(value = "详情")
    public R info(@CurrentAccountId String accountId,@PathVariable("logId") Integer logId) {
        TemplateMsgLog templateMsgLog = templateMsgLogService.getById(logId);

        return R.ok().put(owned(templateMsgLog, accountId) ? templateMsgLog : null);
    }

    /**
     * 保存
     */
    @PostMapping("/save")
    @RequiresPermissions("wx:templatemsglog:save")
    @ApiOperation(value = "保存")
    public R save(@CurrentAccountId String accountId,@RequestBody TemplateMsgLog templateMsgLog) {
        templateMsgLog.setLogId(null);
        templateMsgLog.setAccountId(accountId);
        templateMsgLog.setAppid(wxAccountService.appidOf(accountId));
        templateMsgLogService.save(templateMsgLog);

        return R.ok();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @RequiresPermissions("wx:templatemsglog:update")
    @ApiOperation(value = "修改")
    public R update(@CurrentAccountId String accountId,@RequestBody TemplateMsgLog templateMsgLog) {
        TemplateMsgLog existing = templateMsgLog.getLogId() == null ? null : templateMsgLogService.getById(templateMsgLog.getLogId());
        if (!owned(existing, accountId)) {
            return R.error("记录不存在");
        }
        templateMsgLog.setAccountId(existing.getAccountId());
        templateMsgLog.setAppid(existing.getAppid());
        templateMsgLogService.updateById(templateMsgLog);

        return R.ok();
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @RequiresPermissions("wx:templatemsglog:delete")
    @ApiOperation(value = "删除")
    public R delete(@CurrentAccountId String accountId,@RequestBody Integer[] logIds) {
        templateMsgLogService.remove(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<TemplateMsgLog>()
                .eq("account_id", accountId).in("log_id", Arrays.asList(logIds)));

        return R.ok();
    }

}
