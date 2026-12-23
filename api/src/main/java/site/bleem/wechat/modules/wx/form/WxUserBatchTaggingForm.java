package site.bleem.wechat.modules.wx.form;

import lombok.Data;
import org.hibernate.validator.constraints.Length;

import javax.validation.constraints.NotNull;
@Data
public class WxUserBatchTaggingForm {
    @NotNull(message = "标签ID不得为空")
    private Long tagid;
    /** 旧字段，userIdList 为空时才用（过渡期兼容）。每次 1~50 个 */
    @Length(min = 1,max = 50,message = "每次处理数量1-50个")
    private String[] openidList;
    /** 粉丝 user_id 列表，优先于 openidList */
    private String[] userIdList;
}
