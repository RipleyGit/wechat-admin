package site.bleem.wechat.modules.wx.form;

import lombok.Data;

/**
 * 设置粉丝备注
 * <p>
 * remark 允许为空串，表示清除备注，所以这里不加非空校验。
 */
@Data
public class WxUserRemarkForm {
    /** 粉丝 user_id（wx_user 主键），运营台用它标识粉丝；为空时退回 openid（过渡期兼容） */
    private String userId;
    private String openid;
    private String remark;
}
