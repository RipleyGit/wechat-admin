package site.bleem.wechat.modules.wx.form;

import lombok.Data;

/**
 * 运营台手工编辑粉丝资料
 * <p>
 * 只有这五个字段（nickname/remark/sex/city/province/country/phone）允许手工改。
 * openid / headimgurl / tagid_list / mini_* 等不由运营维护，不进表单。
 * <p>
 * remark 传空串表示清除备注（和 {@link WxUserRemarkForm} 一致）。
 */
@Data
public class WxUserEditForm {
    private String openid;
    private String nickname;
    private String remark;
    private Integer sex;
    private String city;
    private String province;
    private String country;
    private String phone;
}
