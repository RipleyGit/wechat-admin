package site.bleem.wechat.modules.wx.manage;

import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.wx.config.EventMessageListenerContainerConfig;
import site.bleem.wechat.modules.wx.entity.WxAccount;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;



/**
 * 公众号账号
 *
 * @author niefy
 * @date 2020-06-17 13:56:51
 */
@RestController
@RequestMapping("/manage/wxAccount")
@Api(tags = {"公众号账号-管理后台"})
public class WxAccountManageController {

    @Autowired
    private WxAccountService wxAccountService;

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    /**
     * 列表
     */
    @GetMapping("/list")
    @RequiresPermissions("wx:wxaccount:list")
    @ApiOperation(value = "列表")
    public R list(){
        List<WxAccount> list = wxAccountService.list();

        return R.ok().put(list);
    }


    /**
     * 信息
     */
    @GetMapping("/info/{id}")
    @RequiresPermissions("wx:wxaccount:info")
    @ApiOperation(value = "详情")
    public R info(@PathVariable("id") String id){
        // 路径参数是 accountId；旧调用方传 appid 也能查到
		WxAccount wxAccount = wxAccountService.getByAccountId(id);
        if (wxAccount == null) {
            wxAccount = wxAccountService.getByAppid(id);
        }
        return R.ok().put(wxAccount);
    }

    /**
     * 保存
     */
    @PostMapping("/save")
    @RequiresPermissions("wx:wxaccount:save")
    @ApiOperation(value = "保存")
    public R save(@RequestBody WxAccount wxAccount){
		wxAccountService.saveOrUpdateWxAccount(wxAccount);
        redisTemplate.convertAndSend(EventMessageListenerContainerConfig.WX_ACCOUNT_UPDATE, wxAccount.getAppid());
        return R.ok();
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @RequiresPermissions("wx:wxaccount:delete")
    @ApiOperation(value = "删除")
    public R delete(@RequestBody String[] ids){
        // 请求体是 accountId 数组；旧调用方传 appid 数组也能删
        java.util.Set<String> accountIds = new java.util.LinkedHashSet<>();
        for (String id : ids) {
            String accountId = wxAccountService.appidOf(id) != null ? id : wxAccountService.accountIdOf(id);
            if (accountId != null) accountIds.add(accountId);
        }
        if (!accountIds.isEmpty()) {
            wxAccountService.removeByAccountIds(accountIds);
        }

        return R.ok();
    }

}
