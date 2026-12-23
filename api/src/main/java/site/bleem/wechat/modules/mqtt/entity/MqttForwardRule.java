package site.bleem.wechat.modules.mqtt.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * MQTT 转发规则，与 {@link MqttSubscription} 1:1（uk_subscription_id）。
 *
 * 收到消息后按此规则把 payload 封装成微信客服消息推给 target_openids。
 * 独立成表：转发字段重（openid 数组），订阅列表不必每次带出来。
 */
@Data
@TableName("mqtt_forward_rule")
public class MqttForwardRule implements Serializable {
    private static final long serialVersionUID = 1L;

    /** 消息类型当前只有 text（微信文本客服消息），预留扩展 */
    public static final String MSG_TYPE_TEXT = "text";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long subscriptionId;

    private String msgType;

    /** 目标粉丝 openid 数组 JSON，如 ["oXXX","oYYY"] */
    private String targetOpenids;

    /** 目标粉丝 wx_user.user_id 数组 JSON，与 targetOpenids 一一对应。业务读这一列 */
    private String targetUserIds;

    /** 0 停用 1 启用 */
    private Integer enabled;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Date createTime;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Date updateTime;

    public MqttForwardRule() {
        this.msgType = MSG_TYPE_TEXT;
        this.enabled = 1;
    }
}
