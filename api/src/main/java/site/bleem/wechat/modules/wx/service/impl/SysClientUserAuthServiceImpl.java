package site.bleem.wechat.modules.wx.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import site.bleem.wechat.common.exception.RRException;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.Query;
import site.bleem.wechat.modules.wx.dao.SysClientUserAuthMapper;
import site.bleem.wechat.modules.wx.entity.SysClientUserAuth;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.service.SysClientUserAuthService;
import site.bleem.wechat.modules.wx.service.WxUserService;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class SysClientUserAuthServiceImpl extends ServiceImpl<SysClientUserAuthMapper, SysClientUserAuth>
        implements SysClientUserAuthService {

    private static final Logger logger = LoggerFactory.getLogger(SysClientUserAuthServiceImpl.class);

    @Autowired
    private WxUserService wxUserService;

    @Override
    public PageUtils queryPage(Map<String, Object> params) {
        String userId = (String) params.get("userId");
        String clientCode = (String) params.get("clientCode");
        Object statusParam = params.get("status");

        QueryWrapper<SysClientUserAuth> wrapper = new QueryWrapper<SysClientUserAuth>()
                .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                .eq(StringUtils.hasText(userId), "user_id", userId)
                .eq(StringUtils.hasText(clientCode), "client_code", clientCode);
        if (statusParam != null && StringUtils.hasText(String.valueOf(statusParam))) {
            wrapper.eq("status", Integer.valueOf(String.valueOf(statusParam)));
        }

        IPage<SysClientUserAuth> page = this.page(new Query<SysClientUserAuth>().getPage(params, "id", false), wrapper);
        PageUtils result = new PageUtils(page);
        // 每行附带用户昵称、手机号：收集当页 user_id 一次性查 wx_user，避免 N+1
        result.setList(attachUserInfo(page.getRecords()));
        return result;
    }

    /**
     * 给授权记录拼上用户昵称、手机号。
     *
     * user_type=wx_user 时 user_id 是 wx_user.user_id。
     * 实体里没有这两个展示字段，所以转成 Map 返回，不污染 SysClientUserAuth。
     */
    private List<Map<String, Object>> attachUserInfo(List<SysClientUserAuth> rows) {
        List<Map<String, Object>> list = new ArrayList<>(rows.size());
        if (rows.isEmpty()) return list;

        List<String> userIds = rows.stream()
                .map(SysClientUserAuth::getUserId)
                .filter(StringUtils::hasText)
                .distinct()
                .collect(Collectors.toList());
        Map<String, WxUser> fanByUserId = new LinkedHashMap<>();
        wxUserService.listByUserIds(userIds).forEach(u -> fanByUserId.put(u.getUserId(), u));

        for (SysClientUserAuth r : rows) {
            Map<String, Object> m = new LinkedHashMap<>(16);
            m.put("id", r.getId());
            m.put("userId", r.getUserId());
            m.put("userType", r.getUserType());
            m.put("clientCode", r.getClientCode());
            m.put("clientName", r.getClientName());
            m.put("isDefault", r.getIsDefault());
            m.put("status", r.getStatus());
            m.put("lastLoginAt", r.getLastLoginAt());
            m.put("createTime", r.getCreateTime());
            m.put("updatedAt", r.getUpdatedAt());
            WxUser fan = fanByUserId.get(r.getUserId());
            m.put("miniLinked", fan != null && StringUtils.hasText(fan.getMiniOpenid()));
            m.put("nickname", fan == null ? null : fan.getNickname());
            m.put("userPhone", fan == null ? null : fan.getPhone());
            list.add(m);
        }
        return list;
    }

    @Override
    public List<Map<String, Object>> listGrantableUsers(String keyword) {
        QueryWrapper<WxUser> w = new QueryWrapper<WxUser>()
                .isNotNull("mini_openid")
                .ne("mini_openid", "");
        if (StringUtils.hasText(keyword)) {
            // 按 userId / 昵称 / 手机号模糊找
            w.and(q -> q.like("user_id", keyword)
                    .or().like("nickname", keyword)
                    .or().like("phone", keyword));
        }
        w.orderByDesc("mini_link_time").last("limit 50");

        List<Map<String, Object>> list = new ArrayList<>();
        for (WxUser u : wxUserService.list(w)) {
            Map<String, Object> m = new LinkedHashMap<>(4);
            m.put("userId", u.getUserId());
            m.put("nickname", u.getNickname());
            m.put("userPhone", u.getPhone());
            list.add(m);
        }
        return list;
    }

    @Override
    public List<SysClientUserAuth> listEnabled(String wxUserId) {
        if (!StringUtils.hasText(wxUserId)) return java.util.Collections.emptyList();
        return this.list(new QueryWrapper<SysClientUserAuth>()
                .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                .eq("user_id", wxUserId)
                .eq("status", 1));
    }

    @Override
    public boolean hasAccess(String wxUserId, String clientCode) {
        if (!StringUtils.hasText(wxUserId) || !StringUtils.hasText(clientCode)) return false;
        return this.count(new QueryWrapper<SysClientUserAuth>()
                .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                .eq("user_id", wxUserId)
                .eq("client_code", clientCode)
                .eq("status", 1)) > 0;
    }

    @Override
    public void touchLastLogin(String wxUserId) {
        if (!StringUtils.hasText(wxUserId)) return;
        try {
            this.update(new UpdateWrapper<SysClientUserAuth>()
                    .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                    .eq("user_id", wxUserId)
                    .set("last_login_at", new Date()));
        } catch (Exception e) {
            // 不影响登录主流程
            logger.warn("[用户应用授权] 更新 last_login_at 失败 wxUserId={}", wxUserId, e);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void claimDefault(String wxUserId, String clientCode) {
        if (!StringUtils.hasText(wxUserId) || !StringUtils.hasText(clientCode)) {
            throw new RRException("userId 与 clientCode 不能为空");
        }

        SysClientUserAuth existing = this.getOne(new QueryWrapper<SysClientUserAuth>()
                .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                .eq("user_id", wxUserId)
                .eq("client_code", clientCode), false);

        if (existing == null) {
            SysClientUserAuth auth = new SysClientUserAuth(wxUserId, clientCode);
            auth.setIsDefault(true);
            this.save(auth);
        } else if (!Boolean.TRUE.equals(existing.getIsDefault())) {
            this.update(new UpdateWrapper<SysClientUserAuth>().eq("id", existing.getId()).set("is_default", true));
        }

        // 清掉该用户其他应用的默认标记，保证至多一条为默认
        this.update(new UpdateWrapper<SysClientUserAuth>()
                .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                .eq("user_id", wxUserId)
                .ne("client_code", clientCode)
                .set("is_default", false));

        logger.info("[用户应用授权] 自助开通 wxUserId={} clientCode={}", wxUserId, clientCode);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void grant(String wxUserId, String clientCode, boolean asDefault) {
        if (!StringUtils.hasText(wxUserId) || !StringUtils.hasText(clientCode)) {
            throw new RRException("userId 与 clientCode 不能为空");
        }
        SysClientUserAuth existing = this.getOne(new QueryWrapper<SysClientUserAuth>()
                .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                .eq("user_id", wxUserId)
                .eq("client_code", clientCode), false);
        if (existing == null) {
            if (asDefault) {
                // 至多一条默认：先清掉其他行，再插入这一行
                clearDefault(wxUserId);
            }
            SysClientUserAuth auth = new SysClientUserAuth(wxUserId, clientCode);
            auth.setIsDefault(asDefault);
            this.save(auth);
            logger.info("[用户应用授权] 开通 userId={} clientCode={} default={}", wxUserId, clientCode, asDefault);
        } else if (!Integer.valueOf(1).equals(existing.getStatus())) {
            this.update(new UpdateWrapper<SysClientUserAuth>().eq("id", existing.getId()).set("status", 1));
            logger.info("[用户应用授权] 重新启用 userId={} clientCode={}", wxUserId, clientCode);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adoptMiniOpenidRows(String miniOpenid, String wxUserId) {
        if (!StringUtils.hasText(miniOpenid) || !StringUtils.hasText(wxUserId) || miniOpenid.equals(wxUserId)) {
            return;
        }
        List<SysClientUserAuth> legacy = this.list(new QueryWrapper<SysClientUserAuth>()
                .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                .eq("user_id", miniOpenid));
        // 至多一条默认：粉丝名下已有默认应用时，搬过来的行不再带默认
        boolean hasDefault = this.count(new QueryWrapper<SysClientUserAuth>()
                .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                .eq("user_id", wxUserId)
                .eq("is_default", true)) > 0;
        for (SysClientUserAuth row : legacy) {
            boolean taken = this.count(new QueryWrapper<SysClientUserAuth>()
                    .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                    .eq("user_id", wxUserId)
                    .eq("client_code", row.getClientCode())) > 0;
            if (taken) {
                // 粉丝名下已有这个应用（比如扫码开通过），以粉丝那一行为准
                this.removeById(row.getId());
            } else {
                boolean keepDefault = Boolean.TRUE.equals(row.getIsDefault()) && !hasDefault;
                hasDefault = hasDefault || keepDefault;
                this.update(new UpdateWrapper<SysClientUserAuth>().eq("id", row.getId())
                        .set("user_id", wxUserId)
                        .set("is_default", keepDefault));
            }
        }
        if (!legacy.isEmpty()) {
            logger.info("[用户应用授权] 旧授权改挂到粉丝 miniOpenid={} userId={} rows={}",
                    miniOpenid, wxUserId, legacy.size());
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveByAdmin(SysClientUserAuth auth) {
        if (!StringUtils.hasText(auth.getUserId()) || !StringUtils.hasText(auth.getClientCode())) {
            throw new RRException("userId 与 clientCode 不能为空");
        }
        auth.setUserType(SysClientUserAuth.USER_TYPE_WX_USER);
        if (auth.getStatus() == null) auth.setStatus(1);
        if (auth.getIsDefault() == null) auth.setIsDefault(false);
        // 清空前端可能带上来的敏感字段，本期不接受外部写入
        auth.setAuthIdentifier(null);
        auth.setCredential(null);

        boolean exists = this.count(new QueryWrapper<SysClientUserAuth>()
                .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                .eq("user_id", auth.getUserId())
                .eq("client_code", auth.getClientCode())) > 0;
        if (exists) {
            throw new RRException("该用户已有这个应用的授权记录");
        }

        if (Boolean.TRUE.equals(auth.getIsDefault())) {
            clearDefault(auth.getUserId());
        }
        this.save(auth);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateByAdmin(SysClientUserAuth auth) {
        if (auth.getId() == null) {
            throw new RRException("id 不能为空");
        }
        SysClientUserAuth existing = this.getById(auth.getId());
        if (existing == null) {
            throw new RRException("授权记录不存在");
        }

        // 唯一键不允许改，否则会把两条记录改成同一个人同一个应用
        auth.setUserId(null);
        auth.setUserType(null);
        auth.setClientCode(null);
        // 敏感字段本期不接受外部写入
        auth.setAuthIdentifier(null);
        auth.setCredential(null);

        if (Boolean.TRUE.equals(auth.getIsDefault())) {
            clearDefault(existing.getUserId());
        }
        this.updateById(auth);
    }

    private void clearDefault(String userId) {
        this.update(new UpdateWrapper<SysClientUserAuth>()
                .eq("user_type", SysClientUserAuth.USER_TYPE_WX_USER)
                .eq("user_id", userId)
                .set("is_default", false));
    }
}
