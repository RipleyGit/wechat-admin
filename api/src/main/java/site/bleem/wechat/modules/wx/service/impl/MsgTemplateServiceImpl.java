package site.bleem.wechat.modules.wx.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import site.bleem.wechat.modules.wx.dao.MsgTemplateMapper;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.Query;
import site.bleem.wechat.modules.wx.entity.MsgTemplate;
import site.bleem.wechat.modules.wx.service.MsgTemplateService;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections.CollectionUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.mp.bean.template.WxMpTemplate;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;


@Service("msgTemplateService")
@Slf4j
public class MsgTemplateServiceImpl extends ServiceImpl<MsgTemplateMapper, MsgTemplate> implements MsgTemplateService {

    @org.springframework.beans.factory.annotation.Autowired
    private site.bleem.wechat.modules.wx.service.WxAccountService wxAccountService;

    @Override
    public PageUtils queryPage(Map<String, Object> params) {
        String title = (String) params.get("title");
        String name = (String) params.get("name");
        String accountId = (String) params.get("accountId");
        IPage<MsgTemplate> page = this.page(
            new Query<MsgTemplate>().getPage(params),
            new QueryWrapper<MsgTemplate>()
                .eq(StringUtils.hasText(accountId), "account_id", accountId)
                .like(StringUtils.hasText(title), "title", title)
                .like(StringUtils.hasText(name), "name", name)
        );

        return new PageUtils(page);
    }

    @Override
    public MsgTemplate selectByName(String accountId, String name) {
        Assert.hasText(name, "模板名称不得为空");
        return this.getOne(new QueryWrapper<MsgTemplate>()
            .eq("account_id", accountId)
            .eq("name", name)
            .eq("status", 1)
            .last("LIMIT 1"));
    }

    @Transactional(rollbackFor = Exception.class)
    @Override
    public void syncWxTemplate(String accountId, List<WxMpTemplate> allPrivateTemplateList) throws WxErrorException {
        String appid = wxAccountService.appidOf(accountId);
        List<MsgTemplate> templates = allPrivateTemplateList.stream().map(item -> {
            MsgTemplate t = new MsgTemplate(item, appid);
            t.setAccountId(accountId);
            return t;
        }).collect(Collectors.toList());
        List<String> templateIds = templates.stream().map(MsgTemplate::getTemplateId).collect(Collectors.toList());
        if (CollectionUtils.isNotEmpty(templateIds)) {
            // 只删本公众号的旧行：原来按 template_id 全局删，会误删别的公众号的同 id 模板
            LambdaQueryWrapper<MsgTemplate> qryRoomUser = Wrappers.lambdaQuery();
            qryRoomUser.eq(MsgTemplate::getAccountId, accountId).in(MsgTemplate::getTemplateId, templateIds);
            this.remove(qryRoomUser);
            this.saveBatch(templates);
            return;
        }
        log.info("没有模板 appid {} ", appid);
    }

}
