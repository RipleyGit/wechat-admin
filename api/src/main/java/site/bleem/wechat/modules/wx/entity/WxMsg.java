package site.bleem.wechat.modules.wx.entity;

import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import me.chanjar.weixin.common.api.WxConsts;
import me.chanjar.weixin.mp.bean.message.WxMpXmlMessage;
import me.chanjar.weixin.mp.util.WxMpConfigStorageHolder;

import java.io.Serializable;
import java.util.Date;

/**
 * 微信消息
 * 
 * @author niefy
 * @date 2020-05-14 17:28:34
 */
@Data
@TableName("wx_msg")
public class WxMsg implements Serializable {
	private static final long serialVersionUID = 1L;

	/**
	 * 主键
	 */
	@TableId
	private Long id;
	private String appid;
	/** 所属公众号 wx_account.account_id。业务查询按它筛选，appid 只用于调微信接口 */
	private String accountId;
	/**
	 * 微信用户ID
	 */
	private String openid;
	/** 粉丝 wx_user.user_id。业务查询按它关联，openid 只用于调微信接口 */
	private String userId;
	/**
	 * 消息方向
	 */
	private byte inOut;
	/**
	 * 消息类型
	 */
	private String msgType;
	/**
	 * 消息详情
	 */
	private JSONObject detail;
	/**
	 * 创建时间
	 */
	private Date createTime;

	public static class WxMsgInOut{
		public static final byte IN=0;
		public static final byte OUT=1;
	}

	public WxMsg() {
	}
	public WxMsg(WxMpXmlMessage wxMessage) {
		this.openid=wxMessage.getFromUser();
		this.appid= WxMpConfigStorageHolder.get();
		this.inOut = WxMsgInOut.IN;
		this.msgType = wxMessage.getMsgType();
		this.detail = new JSONObject();
		Long createTime = wxMessage.getCreateTime();
		this.createTime = createTime==null?new Date():new Date(createTime*1000);
		if(WxConsts.XmlMsgType.TEXT.equals(this.msgType)){
			this.detail.put("content",wxMessage.getContent());
		}else if(WxConsts.XmlMsgType.IMAGE.equals(this.msgType)){
			this.detail.put("picUrl",wxMessage.getPicUrl());
			this.detail.put("mediaId",wxMessage.getMediaId());
		}else if(WxConsts.XmlMsgType.VOICE.equals(this.msgType)){
			this.detail.put("format",wxMessage.getFormat());
			this.detail.put("mediaId",wxMessage.getMediaId());
			// 微信的语音识别结果。后台开关已确认开启，但实测这个字段恒为空字符串，
			// 三条语音全空（2026-09-27 生产日志），取关重关也一样，所以别指望它。
			// 详见 docs/fan-messaging.md 的语音一节。音频本体由 MediaStoreService 转存，前端 WASM 解码播放。
			this.detail.put("recognition",wxMessage.getRecognition());
		}else if(WxConsts.XmlMsgType.VIDEO.equals(this.msgType) ||
				WxConsts.XmlMsgType.SHORTVIDEO.equals(this.msgType)){
			this.detail.put("thumbMediaId",wxMessage.getThumbMediaId());
			this.detail.put("mediaId",wxMessage.getMediaId());
		}else if(WxConsts.XmlMsgType.LOCATION.equals(this.msgType)){
			this.detail.put("locationX",wxMessage.getLocationX());
			this.detail.put("locationY",wxMessage.getLocationY());
			this.detail.put("scale",wxMessage.getScale());
			this.detail.put("label",wxMessage.getLabel());
		}else if(WxConsts.XmlMsgType.LINK.equals(this.msgType)){
			this.detail.put("title",wxMessage.getTitle());
			this.detail.put("description",wxMessage.getDescription());
			this.detail.put("url",wxMessage.getUrl());
		}else if(WxConsts.XmlMsgType.EVENT.equals(this.msgType)){
			this.detail.put("event",wxMessage.getEvent());
			this.detail.put("eventKey",wxMessage.getEventKey());
		}
	}
	public static WxMsg buildOutMsg(String msgType,String openid,JSONObject detail){
		WxMsg wxMsg = new WxMsg();
		wxMsg.appid= WxMpConfigStorageHolder.get();
		wxMsg.msgType = msgType;
		wxMsg.openid = openid;
		wxMsg.detail = detail;
		wxMsg.createTime=new Date();
		wxMsg.inOut = WxMsgInOut.OUT;
		return wxMsg;
	}
}
