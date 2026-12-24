package site.bleem.wechat.modules.wx.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import site.bleem.wechat.common.utils.Json;
import lombok.Data;

import javax.validation.constraints.NotEmpty;
import java.io.Serializable;
import java.sql.Time;
import java.util.Date;

/**
 * 自动回复规则
 * @author Nifury
 * @date 2017-11-1
 */
@Data
@TableName("wx_msg_reply_rule")
public class MsgReplyRule implements Serializable {
    private static final long serialVersionUID = 1L;
    public static final String REPLY_TYPE_FORWARD = "forward";

    /** 触发类型：现有的关键词 / 关注 / 扫码 / 菜单事件回复，也是存量规则的默认值 */
    public static final String TRIGGER_KEYWORD = "keyword";
    /** 触发类型：粉丝发来消息、距上次真实互动超过 48 小时（窗口重开）时发送 */
    public static final String TRIGGER_WINDOW_OPEN = "window_open";
    /** 触发类型：会话收尾提醒，额度将尽或窗口快关闭时发送 */
    public static final String TRIGGER_WINDOW_CLOSING = "window_closing";
    @TableId(type = IdType.AUTO)
    private Long ruleId;
    /**
     * 只在内存里带着（微信推送、调微信接口时用），不再读写库里的 appid 列：
     * 归属一律看 accountId，要 appid 用 WxAccountService.appidOf(accountId)
     */
    @TableField(exist = false)
    private String appid;
    /** 所属公众号 wx_account.account_id。业务查询按它筛选，appid 只用于调微信接口 */
    private String accountId;
    @NotEmpty(message = "规则名称不得为空")
    private String ruleName;
    @NotEmpty(message = "匹配关键词不得为空")
    private String matchValue;
    private boolean exactMatch;
    private String matchMode;
    private String eventType;
    /** 触发类型，见 TRIGGER_* 常量。为空按 keyword 处理 */
    private String triggerType;
    /** 收尾提醒：本轮已发满该值减 1 条即提醒，取值 1~5（5 表示发满 4 条、提醒占最后 1 条额度） */
    private Integer thresholdCount;
    /** 收尾提醒：窗口剩余不足该小时数即提醒 */
    private Integer remindBeforeHours;
    /** 收尾提醒：未命中时的重查间隔（分钟） */
    private Integer recheckMinutes;
    private String replyType;
    @NotEmpty(message = "回复内容不得为空")
    private String replyContent;
    @TableField(value = "`status`")
    private boolean status;
    @TableField(value = "`desc`")
    private String desc;
    private Time effectTimeStart;
    private Time effectTimeEnd;
    private int priority;
    private Date updateTime;

    @Override
    public String toString() {
        return Json.toJsonString(this);
    }
}
