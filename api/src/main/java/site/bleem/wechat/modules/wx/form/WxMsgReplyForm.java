package site.bleem.wechat.modules.wx.form;

import lombok.Data;

import javax.validation.constraints.NotEmpty;

@Data
public class WxMsgReplyForm {
    @NotEmpty(message = "用户信息不得为空")
    /** 粉丝 user_id（wx_user 主键）；为空时退回 openid（过渡期兼容） */
    private String userId;
    private String openid;
    @NotEmpty(message = "回复类型不得为空")
    private String replyType;
    @NotEmpty(message = "回复内容不得为空")
    private String replyContent;
}
