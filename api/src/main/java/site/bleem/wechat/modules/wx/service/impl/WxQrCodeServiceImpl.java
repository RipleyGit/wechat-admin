package site.bleem.wechat.modules.wx.service.impl;

import site.bleem.wechat.modules.wx.dao.WxQrCodeMapper;
import site.bleem.wechat.modules.wx.entity.WxQrCode;
import site.bleem.wechat.modules.wx.form.WxQrCodeForm;
import site.bleem.wechat.modules.wx.service.WxQrCodeService;
import lombok.RequiredArgsConstructor;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.mp.bean.result.WxMpQrCodeTicket;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.Map;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.Query;
import org.springframework.util.StringUtils;


@Service("wxQrCodeService")
@RequiredArgsConstructor
public class WxQrCodeServiceImpl extends ServiceImpl<WxQrCodeMapper, WxQrCode> implements WxQrCodeService {
    private final WxMpService wxService;

    @org.springframework.beans.factory.annotation.Autowired
    private site.bleem.wechat.modules.wx.service.WxAccountService wxAccountService;

    @Override
    public PageUtils queryPage(Map<String, Object> params) {
        String sceneStr = (String) params.get("sceneStr");
        String accountId = (String) params.get("accountId");
        IPage<WxQrCode> page = this.page(
            new Query<WxQrCode>().getPage(params),
            new QueryWrapper<WxQrCode>()
                    .eq(StringUtils.hasText(accountId), "account_id", accountId)
                    .like(StringUtils.hasText(sceneStr), "scene_str", sceneStr)
        );

        return new PageUtils(page);
    }

    /**
     * 创建公众号带参二维码
     *
     *
     * @param accountId 公众号 account_id
     * @param form
     * @return
     */
    @Override
    public WxMpQrCodeTicket createQrCode(String accountId, WxQrCodeForm form) throws WxErrorException {
        // 生成二维码调微信接口，只认 appid
        String appid = wxAccountService.appidOf(accountId);
        wxService.switchoverTo(appid);
        WxMpQrCodeTicket ticket;
        if (form.getIsTemp()) {//创建临时二维码
            ticket = wxService.getQrcodeService().qrCodeCreateTmpTicket(form.getSceneStr(), form.getExpireSeconds());
        } else {//创建永久二维码
            ticket = wxService.getQrcodeService().qrCodeCreateLastTicket(form.getSceneStr());
        }
        WxQrCode wxQrCode = new WxQrCode(form,appid);
        wxQrCode.setAccountId(accountId);
        wxQrCode.setTicket(ticket.getTicket());
        wxQrCode.setUrl(ticket.getUrl());
        if (form.getIsTemp()) {
            wxQrCode.setExpireTime(new Date(System.currentTimeMillis() + ticket.getExpireSeconds() * 1000L));
        }
        this.save(wxQrCode);
        return ticket;
    }

}
