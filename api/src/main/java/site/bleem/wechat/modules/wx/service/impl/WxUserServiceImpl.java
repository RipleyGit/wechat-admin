package site.bleem.wechat.modules.wx.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import site.bleem.wechat.common.exception.RRException;
import site.bleem.wechat.common.utils.Query;
import site.bleem.wechat.config.TaskExcutor;
import site.bleem.wechat.modules.wx.dao.WxUserMapper;
import site.bleem.wechat.modules.wx.entity.WxUser;
import site.bleem.wechat.modules.wx.form.WxUserEditForm;
import site.bleem.wechat.modules.wx.service.WxAccountService;
import site.bleem.wechat.modules.wx.service.WxUserService;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.mp.api.WxMpService;
import me.chanjar.weixin.mp.api.WxMpUserService;
import me.chanjar.weixin.mp.bean.result.WxMpUser;
import me.chanjar.weixin.mp.bean.result.WxMpUserList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * @author Nifury
 * @date 2017-9-27
 */
@Service
public class WxUserServiceImpl extends ServiceImpl<WxUserMapper, WxUser> implements WxUserService {
    Logger logger = LoggerFactory.getLogger(this.getClass());
    private static final String SYNC_LOCK_KEY = "wx:user:sync:lock";

    @Autowired
    private WxUserMapper userMapper;
	@Autowired
	private WxMpService wxMpService;
    @Autowired
    private RedisTemplate<String, Object> redisTemplate;
    @Autowired
    private WxAccountService wxAccountService;

    @Override
    public IPage<WxUser> queryPage(Map<String, Object> params) {
        String userId = (String) params.get("userId");
        String nickname = (String) params.get("nickname");
		String accountId = (String) params.get("accountId");
		String city = (String) params.get("city");
		String tagId = (String) params.get("tagid");
		String qrSceneStr = (String) params.get("qrSceneStr");
		QueryWrapper<WxUser> wrapper = new QueryWrapper<WxUser>()
				.eq(StringUtils.hasText(accountId), "account_id", accountId)
                .eq(StringUtils.hasText(userId), "user_id", userId)
                .like(StringUtils.hasText(nickname), "nickname", nickname)
				.eq(StringUtils.hasText(city), "city", city)
				.eq(StringUtils.hasText(qrSceneStr), "qrSceneStr", qrSceneStr);
		if (StringUtils.hasText(tagId)) {
			String[] tagIds = tagId.split(",");
			wrapper.and(w -> {
				for (int i = 0; i < tagIds.length; i++) {
					if (i == 0) {
						w.apply("JSON_CONTAINS(tagid_list,{0})", tagIds[0]);
					} else {
						w.or().apply("JSON_CONTAINS(tagid_list,{0})", tagIds[i]);
					}
				}
			});
		}
        return this.page(new Query<WxUser>().getPage(params), wrapper);
    }

    /**
     * 根据openid更新用户信息
     *
     * @param openid
     * @return
     */
    @Override
    public WxUser refreshUserInfo(String openid,String appid) {
        try {
			// 获取微信用户基本信息
			logger.info("更新用户信息，openid={}",openid);
			wxMpService.switchover(appid);
			WxMpUser userWxInfo = wxMpService.getUserService().userInfo(openid, null);
			if (userWxInfo == null) {
				logger.error("获取不到用户信息，无法更新,openid:{}",openid);
				return null;
			}
			WxUser user = new WxUser(userWxInfo,appid);
			// 走 updateOrInsert（空值跳过）而不是 saveOrUpdate：微信对没设置的 remark 返回
			// 空串，saveOrUpdate 会把它当有效值写进去，冲掉运营在后台填的备注。
			this.updateOrInsert(user);
			return user;
		} catch (Exception e) {
			logger.error("更新用户信息失败,openid:{}",openid);
		}
		return null;
    }

    /**
	 * 异步批量同步用户信息
	 * @param openidList
	 */
	@Override
	@Async
	public void refreshUserInfoAsync(String[] openidList,String appid) {
		logger.info("批量更新用户信息：任务开始");
		for(String openid:openidList){
			wxMpService.switchover(appid);
			TaskExcutor.submit(()->this.refreshUserInfo(openid,appid));
		}
		logger.info("批量更新用户信息：任务全部添加到线程池");
	}

    /**
     * 数据存在时更新，否则新增
     *
     * @param user
     */
    @Override
    public void updateOrInsert(WxUser user) {
        // 业务按 account_id 筛粉丝，入库时同步填上
        if (!StringUtils.hasText(user.getAccountId())) {
            user.setAccountId(wxAccountService.accountIdOf(user.getAppid()));
        }
        boolean exists = this.count(new QueryWrapper<WxUser>().eq("openid", user.getOpenid())) > 0;
        if (!exists) {
            user.ensureUserId();
            userMapper.insert(user);
            return;
        }
        UpdateWrapper<WxUser> update = new UpdateWrapper<WxUser>().eq("openid", user.getOpenid());
        if (StringUtils.hasText(user.getAppid())) update.set("appid", user.getAppid());
        if (StringUtils.hasText(user.getAccountId())) update.set("account_id", user.getAccountId());
        if (StringUtils.hasText(user.getNickname())) update.set("nickname", user.getNickname());
        if (user.getSex() != null) update.set("sex", user.getSex());
        if (StringUtils.hasText(user.getCity())) update.set("city", user.getCity());
        if (StringUtils.hasText(user.getProvince())) update.set("province", user.getProvince());
        if (StringUtils.hasText(user.getCountry())) update.set("country", user.getCountry());
        if (StringUtils.hasText(user.getHeadimgurl())) update.set("headimgurl", user.getHeadimgurl());
        if (StringUtils.hasText(user.getUnionid())) update.set("unionid", user.getUnionid());
        if (StringUtils.hasText(user.getRemark())) update.set("remark", user.getRemark());
        if (StringUtils.hasText(user.getSubscribeScene())) update.set("subscribe_scene", user.getSubscribeScene());
        if (StringUtils.hasText(user.getQrSceneStr())) update.set("qr_scene_str", user.getQrSceneStr());
        if (user.getSubscribeTime() != null) update.set("subscribe_time", user.getSubscribeTime());
        if (user.getTagidList() != null) update.set("tagid_list", user.getTagidList());
        update.set("subscribe", user.isSubscribe());
        if (StringUtils.hasText(user.getPhone())) update.set("phone", user.getPhone());
        this.update(update);
    }

    /**
     * 设置粉丝备注
     * <p>
     * 先调微信接口，成功了再写库：顺序反过来的话，微信那边失败（比如粉丝已取关、
     * openid 不属于这个公众号）本地就留下了一条微信侧并不存在的备注。
     * 微信报错直接往上抛，RRExceptionHandler 会把 errmsg 原样返回给前端。
     */
    @Override
    public void updateRemark(WxUser fan, String remark) throws WxErrorException {
        String value = remark == null ? "" : remark.trim();
        // 微信接口只认 appid + openid
        wxMpService.switchoverTo(wxAccountService.appidOf(fan.getAccountId()));
        wxMpService.getUserService().userUpdateRemark(fan.getOpenid(), value);
        logger.info("设置粉丝备注，userId={}，remark={}", fan.getUserId(), value);
        // 不走 saveOrUpdate/updateOrInsert：那两条路都会跳过空串，清空备注就写不下去了
        this.update(new UpdateWrapper<WxUser>().eq("user_id", fan.getUserId()).set("remark", value));
    }

    /**
     * 运营台手工编辑粉丝资料（粉丝列表「编辑」弹窗）。
     * <p>
     * remark 走 {@link #updateRemark}（先调微信成功再写库，顺序反了会留下微信侧不存在的备注）；
     * nickname/sex/city/province/country/phone 微信没有运营写入接口，只写本地库。
     * <p>
     * 两类字段更新语义不同，别混淆：
     * 这里是「按表单实际值精确写入」（运营清空就写空），同步走的是 {@link #updateOrInsert}
     * 的「空值跳过」。正因为同步会跳空，运营填的这些值才不会被微信的空串冲掉。
     */
    @Override
    public void updateEditable(WxUser fan, WxUserEditForm form) throws WxErrorException {
        Assert.notNull(fan, "粉丝不存在");
        // 备注只在真变化时才调微信：改城市/手机号不该被一次微信抖动连带失败
        String remark = form.getRemark() == null ? "" : form.getRemark().trim();
        String currentRemark = fan.getRemark() == null ? "" : fan.getRemark();
        if (!currentRemark.equals(remark)) {
            this.updateRemark(fan, remark);
        }

        this.update(new UpdateWrapper<WxUser>().eq("user_id", fan.getUserId())
                .set("nickname", form.getNickname())
                .set("sex", form.getSex())
                .set("city", form.getCity())
                .set("province", form.getProvince())
                .set("country", form.getCountry())
                .set("phone", form.getPhone()));
    }

    @Override
    public WxUser getByUserId(String userId) {
        if (!StringUtils.hasText(userId)) return null;
        return this.getById(userId);
    }

    @Override
    public List<WxUser> listByUserIds(Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) return Collections.emptyList();
        return this.listByIds(userIds);
    }

    @Override
    public WxUser getByOpenid(String openid) {
        if (!StringUtils.hasText(openid)) return null;
        return this.getOne(new QueryWrapper<WxUser>().eq("openid", openid).last("LIMIT 1"), false);
    }

    @Override
    public List<WxUser> listByOpenids(Collection<String> openids) {
        if (openids == null || openids.isEmpty()) return Collections.emptyList();
        return this.list(new QueryWrapper<WxUser>().in("openid", openids));
    }

    @Override
    public boolean removeByUserIds(String accountId, Collection<String> userIds) {
        if (userIds == null || userIds.isEmpty()) return false;
        return this.remove(new QueryWrapper<WxUser>().eq("account_id", accountId).in("user_id", userIds));
    }

    @Override
    public WxUser requireFan(String accountId, String userId, String openid) {
        if (!StringUtils.hasText(accountId)) {
            throw new RRException("请先选择公众号");
        }
        WxUser fan;
        String ref;
        if (StringUtils.hasText(userId)) {
            fan = this.getByUserId(userId);
            ref = userId;
        } else if (StringUtils.hasText(openid)) {
            fan = this.getByOpenid(openid);
            ref = openid;
        } else {
            throw new RRException("userId 不能为空");
        }
        if (fan == null || !accountId.equals(fan.getAccountId())) {
            throw new RRException("粉丝不存在：" + ref);
        }
        return fan;
    }

    @Override
    public List<WxUser> requireFans(String accountId, Collection<String> userIds, Collection<String> openids) {
        if (!StringUtils.hasText(accountId)) {
            throw new RRException("请先选择公众号");
        }
        boolean byUserId = userIds != null && !userIds.isEmpty();
        Collection<String> refs = byUserId ? userIds : openids;
        if (refs == null || refs.isEmpty()) {
            return Collections.emptyList();
        }
        String column = byUserId ? "user_id" : "openid";
        Map<String, WxUser> byRef = new java.util.HashMap<>();
        for (WxUser fan : this.list(new QueryWrapper<WxUser>().eq("account_id", accountId).in(column, refs))) {
            byRef.put(byUserId ? fan.getUserId() : fan.getOpenid(), fan);
        }
        List<String> missing = refs.stream().filter(r -> !byRef.containsKey(r)).collect(Collectors.toList());
        if (!missing.isEmpty()) {
            throw new RRException("以下粉丝不存在：" + String.join(", ", missing));
        }
        return refs.stream().distinct().map(byRef::get).collect(Collectors.toList());
    }

    @Override
    public String ensureUserId(String appid, String openid) {
        if (!StringUtils.hasText(openid)) return null;
        WxUser fan = this.getByOpenid(openid);
        if (fan == null && StringUtils.hasText(appid)) {
            // 本地还没这个粉丝（比如同步前就发来了消息）：从微信拉资料入库，拿到 user_id
            fan = this.refreshUserInfo(openid, appid);
            if (fan != null && !StringUtils.hasText(fan.getUserId())) {
                fan = this.getByOpenid(openid);
            }
        }
        return fan == null ? null : fan.getUserId();
    }

    @Override
    public Map<String, String> userIdsByOpenids(Collection<String> openids) {
        Map<String, String> result = new java.util.HashMap<>();
        for (WxUser fan : this.listByOpenids(openids)) {
            result.put(fan.getOpenid(), fan.getUserId());
        }
        return result;
    }

    @Override
    public void unsubscribe(String openid) {
        userMapper.unsubscribe(openid);
    }
    
    /**
	 * 同步用户列表,公众号一次拉取调用最多拉取10000个关注者的OpenID，可以通过传入nextOpenid参数多次拉取
	 */
    @Override
	@Async
    public void syncWxUsers(String appid) {
		// 同步较慢，用 Redis SET NX 防止多实例/多线程重复执行
		Boolean acquired = redisTemplate.opsForValue().setIfAbsent(SYNC_LOCK_KEY, appid, Duration.ofHours(1));
		Assert.isTrue(Boolean.TRUE.equals(acquired), "后台有同步任务正在进行中，请稍后重试");
		try {
			wxMpService.switchoverTo(appid);
			logger.info("同步公众号粉丝列表：任务开始");
			boolean hasMore=true;
			String nextOpenid=null;
			WxMpUserService wxMpUserService = wxMpService.getUserService();
			int page=1;
			while (hasMore){
				WxMpUserList wxMpUserList = wxMpUserService.userList(nextOpenid);//拉取openid列表，每次最多1万个
				logger.info("拉取openid列表：第{}页，数量：{}",page++,wxMpUserList.getCount());
				List<String> openids = wxMpUserList.getOpenids();
				this.syncWxUsers(openids,appid);
				nextOpenid=wxMpUserList.getNextOpenid();
				hasMore=StringUtils.hasText(nextOpenid) && wxMpUserList.getCount()>=10000;
			}
			logger.info("同步公众号粉丝列表：完成");
		} catch (WxErrorException e) {
			logger.error("同步公众号粉丝出错:",e);
		} finally {
			redisTemplate.delete(SYNC_LOCK_KEY);
		}
	}

	/**
	 * 通过传入的openid列表，同步用户列表
	 * @param openids
	 */
	@Override
	public void syncWxUsers(List<String> openids,String appid) {
		if(openids.size()<1) {
            return;
        }
		final String batch=openids.get(0).substring(20);//截取首个openid的一部分做批次号（打印日志时使用，无实际意义）
		WxMpUserService wxMpUserService = wxMpService.getUserService();
		int start=0,batchSize=openids.size(),end=Math.min(100,batchSize);
		logger.info("开始处理批次：{}，批次数量：{}",batch,batchSize);
		while (start<end && end<=batchSize){//分批处理,每次最多拉取100个用户信息
			final int finalStart = start,finalEnd = end;
			final List<String> subOpenids=openids.subList(finalStart,finalEnd);
			TaskExcutor.submit(()->{//使用线程池同步数据，否则大量粉丝数据需同步时会很慢
				logger.info("同步批次:【{}--{}-{}】，数量：{}",batch, finalStart, finalEnd,subOpenids.size());
				wxMpService.switchover(appid);
				List<WxMpUser> wxMpUsers = null;//批量获取用户信息，每次最多100个
				try {
					wxMpUsers = wxMpUserService.userInfoList(subOpenids);
				} catch (WxErrorException e) {
					logger.error("同步出错，批次：【{}--{}-{}】，错误信息：{}",batch, finalStart, finalEnd,e);
				}
				if(wxMpUsers!=null && !wxMpUsers.isEmpty()){
					List<WxUser> wxUsers=wxMpUsers.parallelStream().map(item->new WxUser(item,appid)).collect(Collectors.toList());
					// 逐条 updateOrInsert（空值跳过）而不是 saveOrUpdateBatch：MyBatis-Plus 默认
					// NOT_NULL 策略只跳 null 不跳空串，微信对没设置的 remark 返回 ""，会把运营
					// 后台填的备注冲掉。updateOrInsert 按 hasText 逐字段判断，空串一并跳过。
					for (WxUser wxUser : wxUsers) {
						this.updateOrInsert(wxUser);
					}
				}
			});
			start=end;
			end=Math.min(end+100,openids.size());
		}
		logger.info("批次：{}处理完成",batch);
	}

}
