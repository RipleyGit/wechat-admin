package site.bleem.wechat.common.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 运营台当前选中的公众号 account_id（wx_account 主键），注入到 controller 参数上。
 *
 * 来自 cookie accountId，由 {@link site.bleem.wechat.config.CurrentAccountResolver} 解析并校验存在。
 * 业务查询按 account_id 走；要调微信接口时再用 WxAccountService.appidOf 换 appid。
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface CurrentAccountId {
    /** 为 true 时解析不到就报「请先选择公众号」 */
    boolean required() default true;
}
