package cn.iocoder.yudao.module.tk.framework.openapi;

import cn.iocoder.yudao.framework.common.enums.WebFilterOrderEnum;
import cn.iocoder.yudao.module.tk.dal.mysql.openapi.TkOpenApiRequestLogMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.filter.OncePerRequestFilter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

@Configuration(proxyBeanMethods = false)
public class TkOpenApiWebConfiguration {

    @Bean
    public FilterRegistrationBean<OncePerRequestFilter> tkBusinessVideoPartContentTypeFilter() {
        FilterRegistrationBean<OncePerRequestFilter> bean = new FilterRegistrationBean<>();
        bean.setFilter(new OncePerRequestFilter() {
            @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws IOException, ServletException {
                if (TkOpenApiAuthenticationFilter.isBusinessVideoPart(request)
                        && !"application/octet-stream".equalsIgnoreCase(request.getContentType())) {
                    response.setStatus(415);
                    response.setContentType("application/json");
                    response.getWriter().write("{\"code\":\"BUSINESS_VIDEO_UPLOAD_INVALID\",\"msg\":\"Use application/octet-stream\"}");
                    return;
                }
                chain.doFilter(request, response);
            }
        });
        bean.setOrder(WebFilterOrderEnum.REQUEST_BODY_CACHE_FILTER - 1);
        bean.addUrlPatterns("/admin-api/tk/open/v2/tiktok-business/video-uploads/*");
        return bean;
    }

    @Bean
    public FilterRegistrationBean<TkOpenApiAuthenticationFilter> tkOpenApiAuthenticationFilter(
            TkOpenApiAuthenticationService authenticationService,
            TkOpenApiRequestLogMapper requestLogMapper,
            @Value("${tk.open-api.max-signed-body-bytes:8388608}") int maxSignedBodyBytes) {
        FilterRegistrationBean<TkOpenApiAuthenticationFilter> bean = new FilterRegistrationBean<>();
        bean.setFilter(new TkOpenApiAuthenticationFilter(authenticationService, requestLogMapper, maxSignedBodyBytes));
        bean.setOrder(WebFilterOrderEnum.REQUEST_BODY_CACHE_FILTER + 2);
        bean.addUrlPatterns("/*");
        return bean;
    }
}
