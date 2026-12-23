package site.bleem.wechat.modules.wx.controller;

import site.bleem.wechat.common.utils.R;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.form.WxUserTaggingForm;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.modules.wx.service.WxUserService;
import site.bleem.wechat.modules.wx.service.WxUserTagsService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import lombok.RequiredArgsConstructor;
import me.chanjar.weixin.common.error.WxError;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.mp.api.WxMpService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

/**
 * 粉丝标签
 */
@RestController
@RequestMapping("/wxUserTags")
@RequiredArgsConstructor
@Api(tags = {"粉丝标签"})
public class WxUserTagsController {
    @Autowired
    WxUserTagsService wxUserTagsService;
    @Autowired
    WxUserService wxUserService;
    private final WxMpService wxMpService;
    private final WxAccountService wxAccountService;

    private final H5Identity h5Identity;

    @GetMapping("/userTags")
    @ApiOperation(value = "当前用户的标签")
    public R userTags(@CookieValue(value = H5Identity.ACCOUNT_ID_COOKIE, required = false) String accountId,
                      @CookieValue(value = "appid", required = false) String appid,
                      @CookieValue(value = H5Identity.USER_ID_COOKIE, required = false) String userId,
                      @CookieValue(value = "openid", required = false) String openid) {
        if (userId == null && openid == null) {
            return R.error("none_openid");
        }
        WxUser wxUser = h5Identity.fan(h5Identity.appid(accountId, appid), userId, openid);
        if (wxUser == null) {
            return R.error("not_subscribed");
        }
        return R.ok().put(wxUser.getTagidList());
    }

    @PostMapping("/tagging")
    @ApiOperation(value = "给用户绑定标签")
    public R tagging(@CookieValue(value = H5Identity.ACCOUNT_ID_COOKIE, required = false) String accountId,
                     @CookieValue(value = "appid", required = false) String appid,
                     @CookieValue(value = H5Identity.USER_ID_COOKIE, required = false) String userId,
                     @CookieValue(value = "openid", required = false) String openid,
                     @RequestBody WxUserTaggingForm form) {
        WxUser fan = h5Identity.fan(h5Identity.appid(accountId, appid), userId, openid);
        if (fan == null) {
            return R.error("not_subscribed");
        }
        // 标签打在微信侧，微信接口只认 appid + openid
        this.wxMpService.switchoverTo(wxAccountService.appidOf(fan.getAccountId()));
        try {
            wxUserTagsService.tagging(form.getTagid(), fan.getOpenid());
        }catch (WxErrorException e){
            WxError error = e.getError();
            if(50005==error.getErrorCode()){//未关注公众号
                return R.error("not_subscribed");
            }else {
                return R.error(error.getErrorMsg());
            }
        }
        return R.ok();
    }

    @PostMapping("/untagging")
    @ApiOperation(value = "解绑标签")
    public R untagging(@CookieValue(value = H5Identity.ACCOUNT_ID_COOKIE, required = false) String accountId,
                       @CookieValue(value = "appid", required = false) String appid,
                       @CookieValue(value = H5Identity.USER_ID_COOKIE, required = false) String userId,
                       @CookieValue(value = "openid", required = false) String openid,
                       @RequestBody WxUserTaggingForm form) throws WxErrorException {
        WxUser fan = h5Identity.fan(h5Identity.appid(accountId, appid), userId, openid);
        if (fan == null) {
            return R.error("not_subscribed");
        }
        this.wxMpService.switchoverTo(wxAccountService.appidOf(fan.getAccountId()));
        wxUserTagsService.untagging(form.getTagid(), fan.getOpenid());
        return R.ok();
    }
}
