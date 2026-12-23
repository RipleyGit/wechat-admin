package site.bleem.wechat.modules.wx.manage;

import site.bleem.wechat.common.annotation.CurrentAccountId;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.sys.controller.AbstractController;
import site.bleem.wechat.modules.wx.form.WxUserBatchTaggingForm;
import site.bleem.wechat.modules.wx.form.WxUserTagForm;
import site.bleem.wechat.modules.wx.service.WxUserTagsService;
import site.bleem.wechat.modules.wx.service.WxUserService;
import site.bleem.wechat.common.exception.RRException;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.mp.bean.tag.WxUserTag;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;

/**
 * 公众号用户标签
 */
@RestController
@RequestMapping("/manage/wxUserTags")
@Api(tags = {"公众号用户标签-管理后台"})
public class WxUserTagsManageController extends AbstractController {

    @Autowired
    private WxUserTagsService wxUserTagsService;
    @Autowired
    private WxUserService wxUserService;
    @Autowired
    private WxAccountService wxAccountService;

    /** 标签都存在微信侧，没有本地表；接口拿 accountId，调微信前换成 appid */
    private String appidOf(String accountId) {
        return wxAccountService.appidOf(accountId);
    }

    /**
     * 查询用户标签
     */
    @GetMapping("/list")
    @RequiresPermissions("wx:wxuser:info")
    @ApiOperation(value = "列表")
    public R list(@CurrentAccountId String accountId) throws WxErrorException {
        List<WxUserTag> wxUserTags =  wxUserTagsService.getWxTags(appidOf(accountId));
        return R.ok().put(wxUserTags);
    }

    /**
     * 修改或新增标签
     */
    @PostMapping("/save")
    @RequiresPermissions("wx:wxuser:save")
    @ApiOperation(value = "保存")
    public R save(@CurrentAccountId String accountId,@RequestBody WxUserTagForm form) throws WxErrorException{
        String appid = appidOf(accountId);
        Long tagid = form.getId();
        if(tagid==null || tagid<=0){
            wxUserTagsService.creatTag(appid,form.getName());
        }else {
            wxUserTagsService.updateTag(appid,tagid,form.getName());
        }
        return R.ok();
    }

    /**
     * 删除标签
     */
    @PostMapping("/delete/{tagid}")
    @RequiresPermissions("wx:wxuser:save")
    @ApiOperation(value = "删除标签")
    public R delete(@CurrentAccountId String accountId,@PathVariable("tagid") Long tagid) throws WxErrorException{
        if(tagid==null || tagid<=0){
            return R.error("标签ID不得为空");
        }
        wxUserTagsService.deleteTag(appidOf(accountId),tagid);
        return R.ok();
    }

    /**
     * 批量给用户打标签
     */
    @PostMapping("/batchTagging")
    @RequiresPermissions("wx:wxuser:save")
    @ApiOperation(value = "批量给用户打标签")
    public R batchTagging(@CurrentAccountId String accountId,@RequestBody WxUserBatchTaggingForm form) throws WxErrorException{
        wxUserTagsService.batchTagging(appidOf(accountId),form.getTagid(),toOpenids(accountId, form));
        return R.ok();
    }
    /**
     * 批量移除用户标签
     */
    @PostMapping("/batchUnTagging")
    @RequiresPermissions("wx:wxuser:save")
    @ApiOperation(value = "批量移除用户标签")
    public R batchUnTagging(@CurrentAccountId String accountId,@RequestBody WxUserBatchTaggingForm form) throws WxErrorException{
        wxUserTagsService.batchUnTagging(appidOf(accountId),form.getTagid(),toOpenids(accountId, form));
        return R.ok();
    }

    /**
     * 运营台传 userIdList（旧页面传 openidList），查出当前公众号下的粉丝，
     * 再取微信接口要的 openid
     */
    private String[] toOpenids(String accountId, WxUserBatchTaggingForm form) {
        List<WxUser> fans = wxUserService.requireFans(accountId,
                form.getUserIdList() == null ? null : Arrays.asList(form.getUserIdList()),
                form.getOpenidList() == null ? null : Arrays.asList(form.getOpenidList()));
        if (fans.isEmpty() || fans.size() > 50) {
            throw new RRException("每次处理数量1-50个");
        }
        return fans.stream().map(WxUser::getOpenid).toArray(String[]::new);
    }

    @DeleteMapping("/refresh")
    @RequiresPermissions("wx:wxuser:info")
    @ApiOperation(value = "刷新Tag【在本系统外更新了tag时使用】")
    public R refreshTagCache(@CurrentAccountId String accountId) throws WxErrorException {
        String appid = appidOf(accountId);
        wxUserTagsService.refreshTagCache(appid, getUser());
        List<WxUserTag> wxUserTags = wxUserTagsService.getWxTags(appid);
        return R.ok().put(wxUserTags);
    }


}
