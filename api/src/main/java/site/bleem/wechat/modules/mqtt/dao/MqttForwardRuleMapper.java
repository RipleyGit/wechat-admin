package site.bleem.wechat.modules.mqtt.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import site.bleem.wechat.modules.mqtt.entity.MqttForwardRule;

@Mapper
public interface MqttForwardRuleMapper extends BaseMapper<MqttForwardRule> {
}
