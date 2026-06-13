package com.mygpt.javabackend.common.security;

import java.io.IOException;
import java.util.Arrays;

import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 解析请求头中的 Bearer token，并在合法时把当前用户写入 Spring Security 上下文。
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String[] PUBLIC_PATHS = {
            "/static/**",
            "/api/health",
            "/api/config",
            "/api/version",
            "/api/changelog",
            "/api/community_sharing",
            "/api/community_sharing/**",
            "/api/models",
            "/api/models/**",
            "/api/v1/auths/signin",
            "/api/v1/auths/signup",
            "/api/v1/auths/email/verification-code"
    };

    private final JwtTokenProvider jwtTokenProvider;
    private final AntPathMatcher antPathMatcher = new AntPathMatcher();

    public JwtAuthenticationFilter(JwtTokenProvider jwtTokenProvider) {
        this.jwtTokenProvider = jwtTokenProvider;
    }

    /**
     * 公开接口和预检请求不做 JWT 解析，减少不必要的开销。
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String requestUri = request.getRequestURI();
        return Arrays.stream(PUBLIC_PATHS).anyMatch(pattern -> antPathMatcher.match(pattern, requestUri));
    }

    /**
     * 从 Authorization 头中提取 token，校验通过后构造 Authentication 并写入上下文。
     */
    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.startsWith("Bearer ")) {
            try {
                if (jwtTokenProvider.validateToken(authorization)) {
                    var claims = jwtTokenProvider.parseClaims(authorization);
                    UserPrincipal principal = jwtTokenProvider.toUserPrincipal(claims);
                    if (principal != null) {
                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(
                                        principal,
                                        null,
                                        principal.getAuthorities()
                                );
                        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    }
                }
            } catch (JwtException exception) {
                // 第一阶段不在过滤器里直接中断请求，避免未接好受保护路径时影响前端联调。
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }
}
