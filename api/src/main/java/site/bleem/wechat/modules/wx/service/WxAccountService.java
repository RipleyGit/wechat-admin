package site.bleem.wechat.modules.wx.service;

import com.baomidou.mybatisplus.extension.service.IService;
import site.bleem.wechat.common.utils.PageUtils;
import site.bleem.wechat.modules.wx.entity.WxAccount;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 公众号账号
 *
 * @author niefy
 * @date 2020-06-17 13:56:51
 */
public interface WxAccountService extends IService<WxAccount> {
    /**
     * 分页查询用户数据
     * @param params 查询参数
     * @return PageUtils 分页结果
     */
    PageUtils queryPage(Map<String, Object> params);

    void loadWxMpConfigStorages();

    boolean saveOrUpdateWxAccount(WxAccount entity);

    /**
     * 按推送密钥找公众号，找不到返回 null
     */
    WxAccount getByNotifySecret(String notifySecret);

    /**
     * 按关联的门户小程序 appid 找公众号，找不到返回 null。
     *
     * mini_appid 上有唯一索引，所以最多命中一行。门户小程序登录时用它定位
     * AppSecret，并据此推出 service_appid。
     */
    WxAccount getByMiniAppid(String miniAppid);

    /**
     * 按 account_id（主键）找公众号，找不到返回 null。等价于 getById
     */
    WxAccount getByAccountId(String accountId);

    /**
     * 按微信 appid 找公众号，找不到返回 null。主键已是 account_id，别再用 getById(appid)
     */
    WxAccount getByAppid(String appid);

    /**
     * account_id → appid，调微信接口前用。查不到返回 null。
     * 两者一一对应且创建后不变，结果缓存在进程内
     */
    String appidOf(String accountId);

    /**
     * appid → account_id，写业务表时同步填 account_id 用。查不到返回 null。缓存同上
     */
    String accountIdOf(String appid);

    /**
     * 按 account_id 删除，并从运行时移除对应的公众号配置
     */
    boolean removeByAccountIds(Collection<String> accountIds);

    /**
     * 按微信 appid 批量查
     */
    List<WxAccount> listByAppids(Collection<String> appids);

    /**
     * 按微信 appid 删除，并从运行时移除对应的公众号配置
     */
    boolean removeByAppids(Collection<String> appids);

    /**
     * 生成新的推送密钥并写库，旧密钥立即失效
     * @return 新密钥明文
     */
    String regenerateNotifySecret(String accountId);
}

