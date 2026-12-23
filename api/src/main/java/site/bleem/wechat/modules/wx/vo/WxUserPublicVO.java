package site.bleem.wechat.modules.wx.vo;

import lombok.Data;
import site.bleem.wechat.modules.wx.entity.WxUser;

import java.io.Serializable;
import java.util.Date;

/**
 * 对外暴露的粉丝信息视图。
 *
 * 只含 userId（18 位短码），不含 openid / appid / unionid / miniOpenid / miniAppid，
 * 避免把微信分配的敏感标识泄露给第三方。
 */
@Data
public class WxUserPublicVO implements Serializable {
    private static final long serialVersionUID = 1L;

    private String userId;
    private String phone;
    private String nickname;
    private Integer sex;
    private String city;
    private String province;
    private String country;
    private String headimgurl;
    private Date subscribeTime;
    private boolean subscribe;
    private String remark;
    private String subscribeScene;
    private String qrSceneStr;

    public static WxUserPublicVO from(WxUser user) {
        if (user == null) return null;
        WxUserPublicVO vo = new WxUserPublicVO();
        vo.setUserId(user.getUserId());
        vo.setPhone(user.getPhone());
        vo.setNickname(user.getNickname());
        vo.setSex(user.getSex());
        vo.setCity(user.getCity());
        vo.setProvince(user.getProvince());
        vo.setCountry(user.getCountry());
        vo.setHeadimgurl(user.getHeadimgurl());
        vo.setSubscribeTime(user.getSubscribeTime());
        vo.setSubscribe(user.isSubscribe());
        vo.setRemark(user.getRemark());
        vo.setSubscribeScene(user.getSubscribeScene());
        vo.setQrSceneStr(user.getQrSceneStr());
        return vo;
    }
}
