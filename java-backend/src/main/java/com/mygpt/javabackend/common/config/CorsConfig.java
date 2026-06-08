package com.mygpt.javabackend.common.config;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
public class CorsConfig {

    /**
     * 显式注册全局 CORS 配置源，供 Spring MVC 和 Spring Security 共用。
     * 这样可以避免某些带 Authorization、自定义头或预检 OPTIONS 的请求只在其中一层生效，另一层仍然拦截。
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();

        // 本项目当前主要用于本地联调，因此放宽到常见的本地开发域名、HTTPS 本地证书域名和局域网访问地址。
        // 同时支持公网域名访问（frp 穿透场景）。
        configuration.setAllowedOriginPatterns(List.of(
                "http://localhost:*",
                "https://localhost:*",
                "http://127.0.0.1:*",
                "https://127.0.0.1:*",
                "http://192.168.*:*",
                "https://192.168.*:*",
                "http://10.*:*",
                "https://10.*:*",
                "http://172.*:*",
                "https://172.*:*",
                "http://www.yfxlab.top",
                "https://www.yfxlab.top",
                "http://yfxlab.top",
                "https://yfxlab.top",
                "null"
        ));
        // 放开常见 HTTP 方法，覆盖前端常用的 CRUD、预检和流式接口场景。
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS", "HEAD"));
        // 允许前端发送 Authorization、Content-Type、x-api-key 等头。
        configuration.setAllowedHeaders(List.of("*"));
        // 显式暴露常用响应头，便于前端读取认证、下载和流式相关信息。
        configuration.setExposedHeaders(List.of("Authorization", "Content-Disposition", "Content-Type"));
        // 允许浏览器携带 Cookie / Authorization 等凭证信息。
        configuration.setAllowCredentials(true);
        // 允许本地私有网络开发场景通过浏览器访问后端。
        configuration.setAllowPrivateNetwork(true);
        // 让浏览器缓存预检结果，减少重复 OPTIONS 请求。
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
