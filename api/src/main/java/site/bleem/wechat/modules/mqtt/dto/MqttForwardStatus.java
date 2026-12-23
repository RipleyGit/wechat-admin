package site.bleem.wechat.modules.mqtt.dto;

import lombok.Data;

/**
 * 一条 MQTT 消息转发给某个粉丝的结果，用于前端在消息气泡上显示状态点。
 */
@Data
public class MqttForwardStatus {

    public static final String SUCCESS = "success";
    public static final String FAILED = "failed";

    /** 接收人 openid */
    private String openid;
    /** 接收人 user_id（wx_user 主键）；查不到粉丝资料时为空，前端退回 openid 作 key */
    private String userId;
    /** 展示名：备注 > 昵称 > openid */
    private String name;
    /** 手机号，粉丝资料里没填就是空 */
    private String phone;
    /** {@link #SUCCESS} 或 {@link #FAILED} */
    private String status;
    /** 失败原因（微信返回的 errmsg），成功时为空 */
    private String error;
}
