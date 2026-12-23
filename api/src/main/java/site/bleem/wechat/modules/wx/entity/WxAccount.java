package site.bleem.wechat.modules.wx.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import me.chanjar.weixin.mp.config.impl.WxMpDefaultConfigImpl;

import javax.validation.constraints.NotEmpty;
import java.io.Serializable;
import java.util.UUID;

/**
 * 公众号账号
 * 
 * @author niefy
 * @date 2020-06-17 13:56:51
 */
@Data
@TableName("wx_account")
public class WxAccount implements Serializable {
	private static final long serialVersionUID = 1L;

	/**
	 * 主键，18 位 UUID 短码。新建时由 WxAccountServiceImpl.saveOrUpdateWxAccount 生成，替代 appid 在外部接口中暴露。
	 */
	@TableId(type = IdType.INPUT)
	private String accountId;
	/**
	 * 微信 appid，唯一键 uk_appid。getById 走的是 accountId，按 appid 查用
	 * {@code WxAccountService.getByAppid}
	 */
	@NotEmpty(message = "appid不得为空")
	private String appid;
	/**
	 * 公众号名称
	 */
	@NotEmpty(message = "名称不得为空")
	private String name;
	/**
	 * 账号类型
	 */
	private int type;
	/**
	 * 认证状态
	 */
	private boolean verified;
	/**
	 * appsecret
	 */
	@NotEmpty(message = "appSecret不得为空")
	private String secret;
	/**
	 * token
	 */
	private String token;
	/**
	 * aesKey
	 */
	private String aesKey;
	/**
	 * 推送网关密钥，对应请求头 X-Notify-Secret，由系统生成，和微信那边的配置无关
	 */
	private String notifySecret;
	/**
	 * 关联的门户小程序 appid，NULL 表示该公众号没有配套小程序。
	 * 全表唯一（uk_mini_appid），登录接口靠它从 miniAppid 反查到本行
	 */
	private String miniAppid;
	/**
	 * 门户小程序的 AppSecret，用于 jscode2session 换取 openid。
	 * 和 secret 一样明文存储，接口只回「是否已配置」不回明文
	 */
	private String miniSecret;
	/**
	 * 扫码回调域名白名单，逗号分隔的主机名（如 pco.bleem.site）。
	 * POST /wx/scan/qrcode 的 callbackUrl 主机名必须精确命中其中之一，为空时一律拒绝
	 */
	private String scanCallbackHosts;

	public WxMpDefaultConfigImpl toWxMpConfigStorage(){
		WxMpDefaultConfigImpl configStorage = new WxMpDefaultConfigImpl();
		configStorage.setAppId(appid);
		configStorage.setSecret(secret);
		configStorage.setToken(token);
		configStorage.setAesKey(aesKey);
		return configStorage;
	}

	/** 生成 18 位 UUID 短码（去横线取前 18 位） */
	public static String generateShortId() {
		return UUID.randomUUID().toString().replace("-", "").substring(0, 18);
	}
}
