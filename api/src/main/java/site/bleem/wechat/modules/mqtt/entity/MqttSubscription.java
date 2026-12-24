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
 * MQTT 订阅配置。方案见 .docs/mqtt-message-queue.md。
 *
 * 一行一个 topic 订阅，重启后由 MqttConnectionService 恢复。
 * appid 是发转发客服消息的公众号，创建时默认带入当前公众号。
 *
 * subscription_id / user_properties 是 MQTT 5 特性，Paho v3 协议不生效，
 * 仅存储展示（前端标注）。
 */
@Data
@TableName("mqtt_subscription")
public class MqttSubscription implements Serializable {
    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 只在内存里带着（微信推送、调微信接口时用），不再读写库里的 appid 列：
     * 归属一律看 accountId，要 appid 用 WxAccountService.appidOf(accountId)
     */
    @TableField(exist = false)
    private String appid;
    /** 所属公众号 wx_account.account_id。业务查询按它筛选，appid 只用于调微信接口 */
    private String accountId;

    /** 订阅主题，支持通配符 + / # */
    private String topic;

    /** QoS 0/1/2 */
    private Integer qos;

    private String alias;

    /** MQTT 5 订阅标识符，v3 协议不生效，仅存储展示 */
    private String subscriptionId;

    /** 用户属性 JSON 数组 [{"key":"k","value":"v"}]，仅存储展示 */
    private String userProperties;

    /** 预留：关键字过滤，NULL 不过滤 */
    private String filterKeyword;

    /** 0 停用（不订阅）1 启用 */
    private Integer enabled;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Date createTime;

    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Date updateTime;

    public MqttSubscription() {
        this.qos = 0;
        this.enabled = 1;
    }
}
