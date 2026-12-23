package site.bleem.wechat.modules.wx.manage;

import site.bleem.wechat.common.annotation.CurrentAppid;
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
import org.springframework.util.StringUtils;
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

    /**
     * 列表
     */
    @GetMapping("/list")
    @RequiresPermissions("wx:wxuser:list")
    @ApiOperation(value = "列表")
    public R list(@CurrentAppid String appid,@RequestParam Map<String, Object> params) throws Exception {
        params.put("appid",appid);
        IPage<WxUser> queryPage = userService.queryPage(params);

        Map<Long, String> tagNameById = userTagsService.getWxTags(appid).stream()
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
     * 列表
     */
    @PostMapping("/listByIds")
    @RequiresPermissions("wx:wxuser:list")
    @ApiOperation(value = "列表-ID查询")
    public R listByIds(@CurrentAppid String appid,@RequestBody String[] openids){
        List<WxUser> users = userService.listByOpenids(Arrays.asList(openids));
        return R.ok().put(users);
    }


    /**
     * 信息
     */
    @GetMapping("/info/{openid}")
    @RequiresPermissions("wx:wxuser:info")
    @ApiOperation(value = "详情")
    public R info(@CurrentAppid String appid,@PathVariable("openid") String openid) {
        WxUser wxUser = userService.getByOpenid(openid);

        return R.ok().put(wxUser);
    }

    /**
     * 同步用户列表
     */
    @PostMapping("/syncWxUsers")
    @RequiresPermissions("wx:wxuser:save")
    @ApiOperation(value = "同步用户列表到数据库")
    public R syncWxUsers(@CurrentAppid String appid) {
        userService.syncWxUsers(appid);

        return R.ok("任务已建立");
    }



    /**
     * 设置粉丝备注
     */
    @PostMapping("/updateRemark")
    @RequiresPermissions("wx:wxuser:save")
    @ApiOperation(value = "设置粉丝备注（同步到微信）")
    public R updateRemark(@CurrentAppid String appid, @RequestBody WxUserRemarkForm form) throws WxErrorException {
        String openid = userService.resolveOpenid(appid, form.getUserId(), form.getOpenid());
        String remark = form.getRemark() == null ? "" : form.getRemark().trim();
        // 微信对备注长度有限制（30字符），提前挡掉，避免前端只拿到一句微信的报错
        if (remark.length() > 30) {
            return R.error("备注长度不得超过30个字符");
        }
        userService.updateRemark(openid, remark, appid);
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
    public R save(@CurrentAppid String appid, @RequestBody WxUserEditForm form) throws WxErrorException {
        // updateEditable 内部按 openid 写库，先把 userId 换成 openid
        form.setOpenid(userService.resolveOpenid(appid, form.getUserId(), form.getOpenid()));
        userService.updateEditable(form, appid);
        return R.ok();
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @RequiresPermissions("wx:wxuser:delete")
    @ApiOperation(value = "删除")
    public R delete(@CurrentAppid String appid,@RequestBody String[] ids) {
        userService.removeByOpenids(Arrays.asList(ids));

        return R.ok();
    }

}
