package site.bleem.wechat.modules.wx.form;

import lombok.Data;
import site.bleem.wechat.common.exception.RRException;

@Data
public class WxMsgReadForm {
    /** 粉丝 user_id（wx_user 主键），运营台用它标识粉丝；为空时退回 openid（过渡期兼容） */
    private String userId;
    private String openid;
    /**
     * 已读到的消息 id，取前端当前渲染到的最大 id
     */
    private Long lastReadMsgId;

    /** 粉丝身份（userId/openid）交由 WxUserService.resolveOpenid 校验，这里只校验位点 */
    public void validate() {
        if (lastReadMsgId == null || lastReadMsgId < 0) {
            throw new RRException("已读位点不合法");
        }
    }
}
