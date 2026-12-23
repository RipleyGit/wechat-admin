package site.bleem.wechat.modules.wx.manage;

import site.bleem.wechat.common.annotation.CurrentAccountId;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.form.WxUserEditForm;
import site.bleem.wechat.modules.wx.form.WxUserRemarkForm;
import site.bleem.wechat.modules.wx.service.WxUserService;
import site.bleem.wechat.modules.wx.service.WxUserTagsService;
import site.bleem.wechat.modules.wx.vo.WxUserVO;
import com.alibaba.fastjson.JSONArray;
import com.baomidou.mybatisplus.core.metadata.IPage;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.mp.bean.tag.WxUserTag;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;


/**
 * 用户表
 *
 * @author niefy
 * @email niefy@qq.com
 * @date 2020-03-07 13:55:23
 */
@RestController
@RequestMapping("/manage/wxUser")
@Api(tags = {"公众号粉丝-管理后台"})
public class WxUserManageController {
    @Autowired
    private WxUserService userService;
    @Autowired
    private WxUserTagsService userTagsService;
    @Autowired
    private WxAccountService wxAccountService;

    /**
     * 列表
     */
    @GetMapping("/list")
    @RequiresPermissions("wx:wxuser:list")
    @ApiOperation(value = "列表")
    public R list(@CurrentAccountId String accountId, @RequestParam Map<String, Object> params) throws Exception {
        params.put("accountId", accountId);
        params.remove("appid");
        IPage<WxUser> queryPage = userService.queryPage(params);

        // 标签名要调微信接口取，只有这里需要 appid
        Map<Long, String> tagNameById = userTagsService.getWxTags(wxAccountService.appidOf(accountId)).stream()
                .collect(Collectors.toMap(WxUserTag::getId, WxUserTag::getName, (a, b) -> a));

        List<WxUserVO> records = queryPage.getRecords().stream().map(user -> {
            WxUserVO vo = new WxUserVO(user);
            JSONArray tagidList = user.getTagidList();
            if (tagidList != null) {
                List<String> tagNames = tagidList.stream()
                        .map(tagid -> tagNameById.get(((Number) tagid).longValue()))
                        .filter(java.util.Objects::nonNull)
                        .collect(Collectors.toList());
                vo.setTagNames(tagNames);
            }
            return vo;
        }).collect(Collectors.toList());

        IPage<WxUserVO> voPage = queryPage.convert(user -> null);
        voPage.setRecords(records);
        PageUtils page = new PageUtils(voPage);

        return R.ok().put(page);
    }

    /**
     * 按 userId 批量查（旧页面传 openid 也能查到）。只返回当前公众号下的粉丝
     */
    @PostMapping("/listByIds")
    @RequiresPermissions("wx:wxuser:list")
    @ApiOperation(value = "列表-ID查询")
    public R listByIds(@CurrentAccountId String accountId, @RequestBody String[] ids) {
        List<String> refs = Arrays.asList(ids);
        List<WxUser> users = userService.list(new QueryWrapper<WxUser>()
                .eq("account_id", accountId)
                .and(w -> w.in("user_id", refs).or().in("openid", refs)));
        return R.ok().put(users);
    }


    /**
     * 信息。路径参数是 userId；旧页面传 openid 也能查到
     */
    @GetMapping("/info/{id}")
    @RequiresPermissions("wx:wxuser:info")
    @ApiOperation(value = "详情")
    public R info(@CurrentAccountId String accountId, @PathVariable("id") String id) {
        WxUser wxUser = userService.getByUserId(id);
        if (wxUser == null) {
            wxUser = userService.getByOpenid(id);
        }
        return R.ok().put(wxUser != null && accountId.equals(wxUser.getAccountId()) ? wxUser : null);
    }

    /**
     * 同步用户列表
     */
    @PostMapping("/syncWxUsers")
    @RequiresPermissions("wx:wxuser:save")
    @ApiOperation(value = "同步用户列表到数据库")
    public R syncWxUsers(@CurrentAccountId String accountId) {
        // 从微信拉粉丝列表，微信接口只认 appid
        userService.syncWxUsers(wxAccountService.appidOf(accountId));

        return R.ok("任务已建立");
    }



    /**
     * 设置粉丝备注
     */
    @PostMapping("/updateRemark")
    @RequiresPermissions("wx:wxuser:save")
    @ApiOperation(value = "设置粉丝备注（同步到微信）")
    public R updateRemark(@CurrentAccountId String accountId, @RequestBody WxUserRemarkForm form) throws WxErrorException {
        WxUser fan = userService.requireFan(accountId, form.getUserId(), form.getOpenid());
        String remark = form.getRemark() == null ? "" : form.getRemark().trim();
        // 微信对备注长度有限制（30字符），提前挡掉，避免前端只拿到一句微信的报错
        if (remark.length() > 30) {
            return R.error("备注长度不得超过30个字符");
        }
        userService.updateRemark(fan, remark);
        return R.ok();
    }

    /**
     * 编辑粉丝资料（运营台粉丝列表「编辑」弹窗）。
     * <p>
     * remark 会同步到微信公众平台，nickname/sex/city/province/country/phone 只写本地库
     * （微信没有运营写入这些字段的接口）。具体见 WxUserService.updateEditable。
     */
    @PostMapping("/save")
    @RequiresPermissions("wx:wxuser:save")
    @ApiOperation(value = "编辑粉丝资料")
    public R save(@CurrentAccountId String accountId, @RequestBody WxUserEditForm form) throws WxErrorException {
        WxUser fan = userService.requireFan(accountId, form.getUserId(), form.getOpenid());
        userService.updateEditable(fan, form);
        return R.ok();
    }

    /**
     * 删除。请求体是 userId 数组；旧页面传 openid 数组也能删
     */
    @PostMapping("/delete")
    @RequiresPermissions("wx:wxuser:delete")
    @ApiOperation(value = "删除")
    public R delete(@CurrentAccountId String accountId, @RequestBody String[] ids) {
        List<String> refs = Arrays.asList(ids);
        List<String> userIds = userService.list(new QueryWrapper<WxUser>()
                        .eq("account_id", accountId)
                        .and(w -> w.in("user_id", refs).or().in("openid", refs)))
                .stream().map(WxUser::getUserId).collect(Collectors.toList());
        userService.removeByUserIds(accountId, userIds);

        return R.ok();
    }

}
