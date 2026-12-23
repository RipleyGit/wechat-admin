package site.bleem.wechat.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {
    private final WxAccountAccessInterceptor wxAccountAccessInterceptor;
    private final CurrentAccountResolver currentAccountResolver;

    public WebMvcConfig(WxAccountAccessInterceptor wxAccountAccessInterceptor,
                        CurrentAccountResolver currentAccountResolver) {
        this.wxAccountAccessInterceptor = wxAccountAccessInterceptor;
        this.currentAccountResolver = currentAccountResolver;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(wxAccountAccessInterceptor)
            .addPathPatterns("/manage/**")
            .excludePathPatterns(
                "/manage/wxAccount/**",
                "/manage/console/accounts",
                "/manage/console/account-config/**"
            );
    }

    /** @CurrentAppid：cookie accountId → appid */
    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(currentAccountResolver);
    }
}
