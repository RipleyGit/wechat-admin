package site.bleem.wechat.common.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 运营台当前选中的公众号 appid，注入到 controller 参数上。
 *
 * 前端只在 cookie 里放 accountId（wx_account 主键），由
 * {@link site.bleem.wechat.config.CurrentAccountResolver} 反查成 appid。
 * 业务代码内部继续用 appid，所以参数类型仍是 appid 字符串。
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface CurrentAppid {
    /** 为 true 时解析不到就报「请先选择公众号」 */
    boolean required() default true;
}
