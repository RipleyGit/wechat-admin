package site.bleem.wechat.modules.mqtt.service;

import com.baomidou.mybatisplus.extension.service.IService;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.modules.mqtt.entity.MqttSubscription;

import java.util.List;
import java.util.Map;

/**
 * MQTT 订阅的管理端业务：CRUD + 转发配置。方案见 .docs/mqtt-message-queue.md。
 */
public interface MqttSubscriptionService extends IService<MqttSubscription> {

    /** 后台列表分页，每行附带转发配置摘要（是否已配、目标数） */
    PageUtils queryPage(Map<String, Object> params);

    /**
     * 新增订阅（及可选的转发配置），并动态 subscribe 到 broker。
     *
     * @param subscription 订阅本体
     * @param forward      转发配置；null 表示不配转发
     */
    void create(MqttSubscription subscription, ForwardConfig forward);

    /**
     * 修改订阅（及转发配置）。topic 变了要先退订旧的再订阅新的；
     * enabled 由 1 变 0 要退订，由 0 变 1 要订阅。
     */
    void update(MqttSubscription subscription, ForwardConfig forward);

    /** 删除订阅：先退订 broker，再删库（转发规则随外键级联删） */
    void delete(Long id);

    /** 某订阅当前的转发配置，没配返回 null */
    ForwardConfig getForward(Long subscriptionId);

    /** 订阅属于该公众号，否则报「订阅不存在」 */
    MqttSubscription requireOwned(String accountId, Long id);

    /**
     * 可选为转发目标的粉丝：按昵称/手机号/userId/openid 搜索，最多 50 条。
     * 不要求已关联小程序——转发目标是任意粉丝。
     */
    List<Map<String, Object>> searchFans(String accountId, String keyword);

    /** 转发配置的传输对象，避免直接把 MqttForwardRule 的 json 字符串字段暴露给前端拼装 */
    class ForwardConfig {
        public boolean enabled;
        public String msgType;
        /** 转发目标的 user_id 列表 */
        public List<String> targetUserIds;
        /** 旧口径：转发目标的 openid 列表。getForward 照旧回填；保存时 targetUserIds 为空才用 */
        public List<String> targetOpenids;
    }
}
