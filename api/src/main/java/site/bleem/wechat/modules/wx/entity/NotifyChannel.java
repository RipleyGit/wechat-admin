package site.bleem.wechat.modules.wx.entity;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableId;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 消息推送通道
 *
 * 一个通道对应一个事件，自带收件人和文案。外部机器带着公众号的推送密钥
 * POST /wx/notify/{code} 触发，页面上也能手动发同一个通道。
 */
@Data
@TableName("wx_notify_channel")
public class NotifyChannel implements Serializable {
    private static final long serialVersionUID = 1L;

    public static final String SEND_TYPE_KEFU = "kefu";
    public static final String SEND_TYPE_TEMPLATE = "template";
    public static final String RECIPIENT_TYPE_TAG = "tag";
    public static final String RECIPIENT_TYPE_OPENID = "openid";
    public static final String CONTENT_MODE_RENDER = "render";
    public static final String CONTENT_MODE_PASSTHROUGH = "passthrough";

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
    /**
     * 通道标识，网关地址用它，在公众号内唯一
     */
    private String code;
    @TableField("`name`")
    private String name;
    private Boolean enabled;
    /**
     * 是否允许网关触发。公众号下所有通道共用一个推送密钥，
     * 这个开关决定拿到密钥的调用方能触发哪些通道
     */
    private Boolean gatewayEnabled;
    /**
     * kefu / template
     */
    private String sendType;
    /**
     * tag / openid
     */
    private String recipientType;
    /**
     * tag 时是标签名，openid 时是逗号分隔的 openid
     */
    private String recipientValue;
    /**
     * recipient_type=openid 时的收件粉丝 wx_user.user_id，逗号分隔，与 recipientValue 同步写。
     * 业务按它解析收件人
     */
    private String recipientUserIds;
    /**
     * render 用 contentTemplate 渲染 / passthrough 直接用调用方传的 content
     */
    private String contentMode;
    /**
     * 客服消息文案，{变量名} 占位
     */
    private String contentTemplate;
    private String templateId;
    /**
     * 模板消息字段映射，[{"name":"keyword1","value":"{branch}"}]
     */
    private JSONArray templateData;
    private String templateUrl;
    /**
     * 最近一次网关请求体，页面预览时当样例用
     */
    private JSONObject lastPayload;
    private String remark;
    private Date createTime;
    private Date updateTime;
}
