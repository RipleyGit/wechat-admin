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
     * @param params 查询参数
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
     * @param openid 粉丝openid
     * @param remark 备注名，传空串表示清除备注
     * @param appid  公众号appid
     */
    void updateRemark(String openid, String remark, String appid) throws WxErrorException;

    /**
     * 运营台手工编辑粉丝资料（运营台「编辑」弹窗）。
     *
     * remark 与 {@link #updateRemark} 一样同步到微信（先调微信成功再写库）；
     * nickname/sex/city/province/country/phone 微信没有运营写入接口，只写本地库。
     * 这几个字段按表单实际值精确写入（允许清空），与同步时的「空值跳过」是两回事。
     *
     * @param form   表单，openid 必填
     * @param appid  公众号appid，remark 同步微信时用
     */
    void updateEditable(WxUserEditForm form, String appid) throws WxErrorException;

    /**
     * 按 user_id（主键）查粉丝，找不到返回 null。等价于 getById
     */
    WxUser getByUserId(String userId);

    /**
     * 批量按 user_id 查粉丝
     */
    List<WxUser> listByUserIds(List<String> userIds);

    /**
     * 按公众号 openid 查粉丝，找不到返回 null。主键已是 user_id，别再用 getById(openid)
     */
    WxUser getByOpenid(String openid);

    /**
     * 按公众号 openid 批量查粉丝
     */
    List<WxUser> listByOpenids(Collection<String> openids);

    /**
     * 按公众号 openid 批量删除
     */
    boolean removeByOpenids(Collection<String> openids);

    /**
     * 运营台入参里的粉丝标识换成 openid。优先用 userId，并校验粉丝属于 appid；
     * userId 为空时退回 openid（过渡期兼容上线前打开的旧页面）。两个都空报错。
     */
    String resolveOpenid(String appid, String userId, String openid);

    /**
     * 批量版 {@link #resolveOpenid}：userIds 非空时按它换（保持入参顺序，有不存在的整批报错），
     * 否则原样返回 openids
     */
    List<String> resolveOpenids(String appid, Collection<String> userIds, Collection<String> openids);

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
