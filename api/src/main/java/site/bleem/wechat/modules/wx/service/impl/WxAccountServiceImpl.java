package site.bleem.wechat.modules.wx.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.common.utils.Query;
import site.bleem.wechat.modules.wx.config.WxHttpProxyProperties;
import site.bleem.wechat.modules.wx.dao.WxAccountMapper;
import site.bleem.wechat.modules.wx.entity.WxAccount;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import lombok.extern.slf4j.Slf4j;
import me.chanjar.weixin.common.redis.WxRedisOps;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.mp.config.impl.WxMpDefaultConfigImpl;
import me.chanjar.weixin.mp.config.impl.WxMpRedisConfigImpl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import javax.annotation.PostConstruct;
import java.security.SecureRandom;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;


@Service("wxAccountService")
@Slf4j
public class WxAccountServiceImpl extends ServiceImpl<WxAccountMapper, WxAccount> implements WxAccountService {

    /**
     * 推送密钥 24 字节随机数，十六进制后 48 位
     */
    private static final int NOTIFY_SECRET_BYTES = 24;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    @Autowired
    private WxMpService wxMpService;

    /** appid ↔ account_id 一一对应且创建后不变，缓存在进程内；删除公众号时移除 */
    private final Map<String, String> appidByAccountId = new ConcurrentHashMap<>();
    private final Map<String, String> accountIdByAppid = new ConcurrentHashMap<>();

    @Autowired
    private WxRedisOps wxRedisOps;

    @Autowired
    private WxHttpProxyProperties httpProxy;

    @Override
    public PageUtils queryPage(Map<String, Object> params) {
        String name = (String) params.get("name");
        IPage<WxAccount> page = this.page(
                new Query<WxAccount>().getPage(params),
                new QueryWrapper<WxAccount>()
                        .like(StringUtils.hasText(name), "name", name)
        );

        return new PageUtils(page);
    }

    @PostConstruct
    public void loadWxMpConfigStorages(){
        log.info("加载公众号配置...");
        if (httpProxy.isEnabled()) {
            log.info("调微信 API 走出站代理 {}:{}", httpProxy.getHost(), httpProxy.getPort());
        }
        List<WxAccount> accountList = this.list();
        if (accountList == null || accountList.isEmpty()) {
            log.info("未读取到公众号配置，请在管理后台添加");
            return;
        }
        log.info("加载到{}条公众号配置",accountList.size());
        accountList.forEach(this::addAccountToRuntime);
        log.info("公众号配置加载完成");
    }

    @Override
    public boolean saveOrUpdateWxAccount(WxAccount entity) {
        Assert.notNull(entity, "WxAccount不得为空");
        Assert.hasText(entity.getAppid(), "appid不得为空");
        // 主键是 account_id，但「是不是同一个公众号」仍按 appid 判断：
        // 已存在就沿用库里的 account_id（不信任调用方传的），不存在才生成新的。
        // 否则表单不带 accountId 时会被当成新行插入，撞 uk_appid。
        WxAccount existing = getByAppid(entity.getAppid());
        entity.setAccountId(existing != null ? existing.getAccountId() : WxAccount.generateShortId());
        boolean saveOrUpdate = saveOrUpdate(entity);
        log.info(" saveOrUpdate {} appid: {} ", saveOrUpdate, entity.getAppid());
        this.addAccountToRuntime(entity);
        return saveOrUpdate;
    }

    @Override
    public WxAccount getByNotifySecret(String notifySecret) {
        // 长度不对的直接挡掉，不为明显错误的值查库
        if (!StringUtils.hasText(notifySecret) || notifySecret.length() != NOTIFY_SECRET_BYTES * 2) {
            return null;
        }
        return this.getOne(new QueryWrapper<WxAccount>().eq("notify_secret", notifySecret).last("LIMIT 1"));
    }

    @Override
    public WxAccount getByMiniAppid(String miniAppid) {
        if (!StringUtils.hasText(miniAppid)) {
            return null;
        }
        return this.getOne(new QueryWrapper<WxAccount>().eq("mini_appid", miniAppid).last("LIMIT 1"));
    }

    @Override
    public WxAccount getByAccountId(String accountId) {
        if (!StringUtils.hasText(accountId)) return null;
        return this.getById(accountId);
    }

    @Override
    public WxAccount getByAppid(String appid) {
        if (!StringUtils.hasText(appid)) return null;
        return this.getOne(new QueryWrapper<WxAccount>().eq("appid", appid).last("LIMIT 1"), false);
    }

    @Override
    public String appidOf(String accountId) {
        if (!StringUtils.hasText(accountId)) return null;
        String cached = appidByAccountId.get(accountId);
        if (cached != null) return cached;
        WxAccount account = getByAccountId(accountId);
        if (account == null) return null;
        remember(account);
        return account.getAppid();
    }

    @Override
    public String accountIdOf(String appid) {
        if (!StringUtils.hasText(appid)) return null;
        String cached = accountIdByAppid.get(appid);
        if (cached != null) return cached;
        WxAccount account = getByAppid(appid);
        if (account == null) return null;
        remember(account);
        return account.getAccountId();
    }

    private void remember(WxAccount account) {
        if (StringUtils.hasText(account.getAccountId()) && StringUtils.hasText(account.getAppid())) {
            appidByAccountId.put(account.getAccountId(), account.getAppid());
            accountIdByAppid.put(account.getAppid(), account.getAccountId());
        }
    }

    private void forget(String accountId, String appid) {
        if (accountId != null) appidByAccountId.remove(accountId);
        if (appid != null) accountIdByAppid.remove(appid);
    }

    @Override
    public boolean removeByAccountIds(Collection<String> accountIds) {
        Assert.notEmpty(accountIds, "WxAccount不得为空");
        List<WxAccount> accounts = this.listByIds(accountIds);
        log.info("同步移除公众号配置");
        for (WxAccount a : accounts) {
            wxMpService.removeConfigStorage(a.getAppid());
            forget(a.getAccountId(), a.getAppid());
        }
        return this.removeByIds(accountIds);
    }

    @Override
    public List<WxAccount> listByAppids(Collection<String> appids) {
        if (appids == null || appids.isEmpty()) return Collections.emptyList();
        return this.list(new QueryWrapper<WxAccount>().in("appid", appids));
    }

    @Override
    public boolean removeByAppids(Collection<String> appids) {
        Assert.notEmpty(appids, "WxAccount不得为空");
        // 更新wxMpService配置
        log.info("同步移除公众号配置");
        appids.forEach(wxMpService::removeConfigStorage);
        appids.forEach(appid -> forget(accountIdByAppid.get(appid), appid));
        return this.remove(new QueryWrapper<WxAccount>().in("appid", appids));
    }

    @Override
    public String regenerateNotifySecret(String accountId) {
        byte[] bytes = new byte[NOTIFY_SECRET_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        StringBuilder secret = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            secret.append(String.format("%02x", b));
        }
        // 只改这一列，不走 saveOrUpdateWxAccount：推送密钥和微信运行时配置无关，不用重新注册账号
        this.update(new UpdateWrapper<WxAccount>().eq("account_id", accountId).set("notify_secret", secret.toString()));
        return secret.toString();
    }

    /**
     * 判断当前账号是存在
     * @param appid
     * @return
     */
    private boolean isAccountInRuntime(String appid){
        try {
            return wxMpService.switchover(appid);
        }catch (NullPointerException e){// sdk bug，未添加任何账号时configStorageMap为null会出错
            return false;
        }
    }
    /**
     * 添加账号到当前程序，如首次添加需初始化configStorageMap
     * @param entity
     */
    private synchronized void addAccountToRuntime(WxAccount entity) {
        String appid = entity.getAppid();
        remember(entity);
        WxMpDefaultConfigImpl config = buildWxMpConfigImpl(entity);
        wxMpService.addConfigStorage(appid, config);
    }

    private WxMpDefaultConfigImpl buildWxMpConfigImpl(WxAccount entity) {
        WxMpRedisConfigImpl configStorage = new WxMpRedisConfigImpl(wxRedisOps, "v1:wx:mp");
        configStorage.setAppId(entity.getAppid());
        configStorage.setSecret(entity.getSecret());
        configStorage.setToken(entity.getToken());
        configStorage.setAesKey(entity.getAesKey());
        // WxMpServiceImpl 只在注册第一个账号时按它的配置建一次 HttpClient（initHttp），
        // 所以每个账号都要带上同一份代理，不能只配某一个。改代理需要重启生效
        if (httpProxy.isEnabled()) {
            configStorage.setHttpProxyHost(httpProxy.getHost());
            configStorage.setHttpProxyPort(httpProxy.getPort());
        }
        return configStorage;
    }


}