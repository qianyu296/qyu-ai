package com.mygpt.javabackend.common.security;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.SecretKey;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 负责 JWT 的生成、解析和基础校验，供登录接口与后续认证过滤器复用。
 */
@Component
public class JwtTokenProvider {

    private final SecretKey signingKey;
    private final long expirationSeconds;

    public JwtTokenProvider(
            @Value("${security.jwt.secret}") String secret,
            @Value("${security.jwt.expiration-seconds:86400}") long expirationSeconds
    ) {
        // 生产环境应使用足够长度且安全管理的密钥，这里先从配置中的 Base64 字符串解码。
        this.signingKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(secret));
        this.expirationSeconds = expirationSeconds;
    }

    /**
     * 根据当前登录用户生成签名 JWT，后续登录接口直接返回该 token。
     */
    public String generateToken(UserPrincipal principal) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("user_id", principal.getId());
        claims.put("name", principal.getName());
        claims.put("role", principal.getRole());
        claims.put("status", principal.getStatus());
        claims.put("permissions", principal.getPermissions());
        return generateToken(principal.getUsername(), claims);
    }

    /**
     * 根据 subject 和附加声明生成 token，方便后续扩展 refresh token 或自定义 claim。
     */
    public String generateToken(String subject, Map<String, Object> claims) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + expirationSeconds * 1000);
        return Jwts.builder()
                .setSubject(subject)
                .setIssuedAt(now)
                .setExpiration(expiry)
                .addClaims(claims == null ? Map.of() : claims)
                .signWith(signingKey, SignatureAlgorithm.HS256)
                .compact();
    }

    /**
     * 解析并校验 JWT，签名或过期不合法时会抛出 JwtException。
     */
    public Claims parseClaims(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(signingKey)
                .build()
                .parseClaimsJws(normalizeToken(token))
                .getBody();
    }

    /**
     * 提取 token 中的主体标识，当前第一阶段使用邮箱作为 subject。
     */
    public String extractUsername(String token) {
        return parseClaims(token).getSubject();
    }

    /**
     * 将 JWT claims 转换为当前系统使用的安全主体对象，供认证过滤器直接装配。
     */
    public UserPrincipal toUserPrincipal(Claims claims) {
        if (claims == null) {
            return null;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> permissions = claims.get("permissions", Map.class);
        return new UserPrincipal(
                asString(claims.get("user_id")),
                claims.getSubject(),
                null,
                asString(claims.get("name")),
                asString(claims.get("role")),
                asString(claims.get("status")),
                permissions
        );
    }

    /**
     * 判断 token 是否有效，供认证过滤器快速拦截非法请求。
     */
    public boolean validateToken(String token) {
        try {
            parseClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException exception) {
            return false;
        }
    }

    /**
     * 统一清理 Bearer 前缀，避免上层调用时重复处理字符串。
     */
    private String normalizeToken(String token) {
        if (token == null) {
            return "";
        }
        String value = token.trim();
        if (value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return value.substring(7).trim();
        }
        return value;
    }

    private String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
