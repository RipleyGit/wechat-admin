package site.bleem.wechat.modules.wx.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.Query;
import site.bleem.wechat.modules.wx.dao.TemplateMsgLogMapper;
import site.bleem.wechat.modules.wx.entity.TemplateMsgLog;
import site.bleem.wechat.modules.wx.service.TemplateMsgLogService;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Map;

@Service
public class TemplateMsgLogServiceImpl extends ServiceImpl<TemplateMsgLogMapper, TemplateMsgLog> implements TemplateMsgLogService {

    @org.springframework.beans.factory.annotation.Autowired
    private site.bleem.wechat.modules.wx.service.WxAccountService wxAccountService;
    @org.springframework.beans.factory.annotation.Autowired
    private site.bleem.wechat.modules.wx.service.WxUserService wxUserService;

    @Override
    public PageUtils queryPage(Map<String, Object> params) {
        String accountId = (String) params.get("accountId");
        IPage<TemplateMsgLog> page = this.page(
            new Query<TemplateMsgLog>().getPage(params),
            new QueryWrapper<TemplateMsgLog>()
                    .eq(StringUtils.hasText(accountId), "account_id", accountId)
        );

        return new PageUtils(page);
    }

    /**
     * 记录log，异步入库
     *
     * @param log
     */
    @Override
    @Async
    public void addLog(TemplateMsgLog log) {
        // 日志只带 appid/touser(openid)，补齐业务列
        if (!StringUtils.hasText(log.getAccountId())) {
            log.setAccountId(wxAccountService.accountIdOf(log.getAppid()));
        }
        if (!StringUtils.hasText(log.getUserId()) && StringUtils.hasText(log.getTouser())) {
            site.bleem.wechat.modules.wx.entity.WxUser fan = wxUserService.getByOpenid(log.getTouser());
            log.setUserId(fan == null ? null : fan.getUserId());
        }
        this.baseMapper.insert(log);
    }
}
