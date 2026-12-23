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
    /** 粉丝 user_id（wx_user 主键），运营台用它标识粉丝；为空时退回 openid（过渡期兼容） */
    private String userId;
    private String openid;
    private String nickname;
    private String remark;
    private Integer sex;
    private String city;
    private String province;
    private String country;
    private String phone;
}
