package com.mygpt.javabackend.common.security;

import static org.springframework.security.config.Customizer.withDefaults;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {

    private static final String[] PUBLIC_PATHS = {
            "/static/**",
            "/api/config",
            "/api/version",
            "/api/changelog",
            "/api/community_sharing",
            "/api/community_sharing/**",
            "/api/models",
            "/api/models/**",
            // 浏览器 img 标签不会携带 Authorization 头，头像接口先放行，保证前端头像能直接显示。
            "/api/v1/users/*/profile/image",
            // 模型头像同样主要由浏览器直接发起请求，因此需要显式放行。
            "/api/v1/models/model/profile/image",
            // 文件内容预览通常由浏览器直接请求，前端也未显式附带 Bearer Token，因此先开放内容读取接口。
            "/api/v1/files/*/content",
            "/api/v1/auths/signin",
            "/api/v1/auths/signup",
            "/api/v1/auths/email/verification-code",
            // 接口文档（springdoc/swagger）默认放行，便于本地与联调查阅。
            // 注意：生产环境如需收紧，应在反向代理层限制或为以下路径单独加鉴权。
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/v3/api-docs/**"
    };

    /**
     * 注册第一阶段可用的安全过滤器链。
     * 当前以保证前后端联调可用为主，先把跨域、无状态会话、统一异常响应和公共接口白名单接好。
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationFilter jwtAuthenticationFilter) throws Exception {
        return http
                // 显式启用 Spring Security 的 CORS 支持，复用 CorsConfig 中定义的规则。
                .cors(withDefaults())
                // 前后端分离接口阶段先关闭 CSRF，避免非浏览器表单场景被额外校验拦截。
                .csrf(AbstractHttpConfigurer::disable)
                // 当前主要走 Token 风格接口，先禁用默认登录页、基础认证和登出处理。
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // 关闭默认缓存头，避免某些前端静态资源或接口响应在开发阶段被浏览器过度缓存。
                .headers(headers -> headers.cacheControl(HeadersConfigurer.CacheControlConfig::disable))
                // 第一阶段按无状态接口处理，后续接 JWT 时无需再切换 Session 策略。
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 先把 JWT 解析过滤器接到 Spring Security 链中；token 合法时会自动写入当前用户上下文。
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .exceptionHandling(exception -> exception
                        // 未登录时统一返回 {"detail":"未登录"}，与前端 err.detail 读取方式保持一致。
                        .authenticationEntryPoint((request, response, authException) ->
                                writeJsonError(response, 401, "未登录"))
                        // 已登录但无权限时统一返回 {"detail":"无权限访问"}。
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writeJsonError(response, 403, "无权限访问"))
                )
                .authorizeHttpRequests(authorize -> authorize
                        // 预检请求必须最先放行，否则浏览器会直接把跨域判成失败，看起来像“接口没通”。
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        // SSE 等异步接口完成后会触发 ASYNC/ERROR 调度，此时响应可能已提交且不再携带原始鉴权上下文。
                        // 初始 REQUEST 已按路径完成鉴权，这里只放行容器内部的收尾调度，避免流式响应结束后被误判为 403。
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        // 前端启动和登录注册依赖的公开接口必须放行。
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        // 认证相关的业务接口已经具备 JWT 解析能力，/api/v1/** 现在要求必须先登录。
                        .requestMatchers("/api/v1/**").authenticated()
                        // 聊天与任务接口现在已经依赖当前登录用户上下文，会话快照与任务开关都需要鉴权后再访问。
                        .requestMatchers("/api/chat/**", "/api/tasks/**").authenticated()
                        // Python 网关回调 Java 的内部接口依赖当前登录用户上下文，必须携带有效 JWT。
                        .requestMatchers("/internal/**").authenticated()
                        // OpenAI 上游连接配置属于后台管理能力，收归管理员鉴权，避免裸奔被任意读取/篡改。
                        .requestMatchers("/openai/**").hasRole("ADMIN")
                        // 默认拒绝：任何未显式放行或声明鉴权的接口都必须先登录，杜绝新增接口忘记加鉴权而裸奔。
                        .anyRequest().authenticated()
                )
                .build();
    }

    /**
     * 提供密码哈希能力，供登录、注册和修改密码等场景复用。
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    private void writeJsonError(jakarta.servlet.http.HttpServletResponse response, int status, String detail)
            throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);

        Map<String, String> body = new LinkedHashMap<>();
        body.put("detail", detail);

        new ObjectMapper().writeValue(response.getWriter(), body);
    }
}
