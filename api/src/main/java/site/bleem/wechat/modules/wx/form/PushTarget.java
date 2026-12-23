package site.bleem.wechat.modules.wx.form;

import lombok.Data;

import java.util.List;

/**
 * 推送收件人。四种来源至少填一个，填多个取并集去重。
 *
 * - openids / phones / nicknames / tagids 任一在系统里不存在，整批 400，不做部分解析
 * - 命中用户里有已取关的，整批 400 返回取关清单；tagid 展开只取 subscribe=1，不触发整批失败
 */
@Data
public class PushTarget {
    private List<String> openids;
    /** 粉丝 user_id（18 位短码），替代 openid 对外暴露。与 openids 同时存在时取并集 */
    private List<String> userIds;
    private List<String> phones;
    private List<String> nicknames;
    private List<Integer> tagids;
    /**
     * 门户小程序 openid（wx_user.mini_openid）。子应用只知道小程序身份时用它，
     * 由关联关系反查服务号粉丝；未关联服务号的整批 400。
     */
    private List<String> miniOpenids;
}
