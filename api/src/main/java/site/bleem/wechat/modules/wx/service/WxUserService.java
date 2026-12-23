package site.bleem.wechat.modules.wx.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import me.chanjar.weixin.common.error.WxErrorException;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.form.WxUserEditForm;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface WxUserService extends IService<WxUser> {
    /**
     * 分页查询用户数据
     * @param params 查询参数：accountId（公众号筛选）、userId、nickname、city、tagid、qrSceneStr
     * @return PageUtils 分页结果
     */
    IPage<WxUser> queryPage(Map<String, Object> params);

    /**
     * 根据openid更新用户信息
     *
     * @param openid
     * @return
     */
    WxUser refreshUserInfo(String openid,String appid);

    /**
     * 异步批量更新用户信息
     * @param openidList
     */
    void refreshUserInfoAsync(String[] openidList,String appid);

    /**
     * 数据存在时更新，否则新增
     *
     * @param user
     */
    void updateOrInsert(WxUser user);

    /**
     * 设置粉丝备注，同步到微信公众平台
     *
     * @param fan    粉丝（requireFan 查出来的那一行）
     * @param remark 备注名，传空串表示清除备注
     */
    void updateRemark(WxUser fan, String remark) throws WxErrorException;

    /**
     * 运营台手工编辑粉丝资料（运营台「编辑」弹窗）。
     *
     * remark 与 {@link #updateRemark} 一样同步到微信（先调微信成功再写库）；
     * nickname/sex/city/province/country/phone 微信没有运营写入接口，只写本地库。
     * 这几个字段按表单实际值精确写入（允许清空），与同步时的「空值跳过」是两回事。
     *
     * @param fan  粉丝（requireFan 查出来的那一行）
     * @param form 表单
     */
    void updateEditable(WxUser fan, WxUserEditForm form) throws WxErrorException;

    /**
     * 按 user_id（主键）查粉丝，找不到返回 null。等价于 getById
     */
    WxUser getByUserId(String userId);

    /**
     * 批量按 user_id 查粉丝
     */
    List<WxUser> listByUserIds(Collection<String> userIds);

    /**
     * 按公众号 openid 查粉丝，找不到返回 null。主键已是 user_id，别再用 getById(openid)
     */
    WxUser getByOpenid(String openid);

    /**
     * 按公众号 openid 批量查粉丝
     */
    List<WxUser> listByOpenids(Collection<String> openids);

    /**
     * 删除某公众号下的粉丝（只删本地库）
     */
    boolean removeByUserIds(String accountId, Collection<String> userIds);

    /**
     * 查出某公众号下的粉丝，找不到或不属于该公众号就报错。
     * 优先用 userId；userId 为空时退回 openid（过渡期兼容旧页面）。两个都空报错。
     */
    WxUser requireFan(String accountId, String userId, String openid);

    /**
     * 批量版 {@link #requireFan}：userIds 非空时按它查（保持入参顺序，有不存在的整批报错），
     * 否则按 openids 查。结果都限定在 accountId 下
     */
    List<WxUser> requireFans(String accountId, Collection<String> userIds, Collection<String> openids);

    /**
     * openid → user_id，写业务表时同步填 user_id 用。本地没有这个粉丝时先从微信拉一次资料入库，
     * 仍拿不到返回 null（业务表的 user_id 留空，迁移脚本的回填会补上）
     */
    String ensureUserId(String appid, String openid);

    /**
     * openid → user_id 批量映射，查不到的 openid 不在结果里
     */
    Map<String, String> userIdsByOpenids(Collection<String> openids);

    /**
     * 取消关注，更新关注状态
     *
     * @param openid
     */
    void unsubscribe(String openid);
    /**
     * 同步用户列表
     */
    void syncWxUsers(String appid);
    
    /**
     * 通过传入的openid列表，同步用户列表
     * @param openids
     */
    void syncWxUsers(List<String> openids,String appid);

}
