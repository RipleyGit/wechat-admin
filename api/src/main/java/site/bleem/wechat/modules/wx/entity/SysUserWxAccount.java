package site.bleem.wechat.modules.wx.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

@Data
@TableName("sys_user_wx_account")
public class SysUserWxAccount implements Serializable {
    private static final long serialVersionUID = 1L;

    private Long userId;
    private String appid;
    /** 所属公众号 wx_account.account_id。业务查询按它筛选，appid 只用于调微信接口 */
    private String accountId;
    private Date createTime;
}
