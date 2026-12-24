package site.bleem.wechat.modules.wx.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 私信已读位点，每个 (appid, openid, 运营账号) 一行
 *
 * 已读状态按运营账号各自独立：A 看过不代表 B 看过。
 * 只存位点不逐条标记，未读数 = 该会话中 id > lastReadMsgId 的入站真实消息条数。
 */
@Data
@TableName("wx_msg_read")
public class WxMsgRead implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId
    private Long id;
    /**
     * 只在内存里带着（微信推送、调微信接口时用），不再读写库里的 appid 列：
     * 归属一律看 accountId，要 appid 用 WxAccountService.appidOf(accountId)
     */
    @TableField(exist = false)
    private String appid;
    /** 所属公众号 wx_account.account_id。业务查询按它筛选，appid 只用于调微信接口 */
    private String accountId;
    private String openid;
    /** 粉丝 wx_user.user_id。userId 字段已被运营 sys_user.user_id 占用 */
    private String fanUserId;
    /**
     * sys_user.user_id
     */
    private Long userId;
    private Long lastReadMsgId;
    private Date updateTime;
}
