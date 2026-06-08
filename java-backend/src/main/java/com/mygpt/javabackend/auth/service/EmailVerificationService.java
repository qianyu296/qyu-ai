package com.mygpt.javabackend.auth.service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.mygpt.javabackend.auth.service.SmtpMailSender.SmtpConfig;
import com.mygpt.javabackend.common.api.ApiResponse;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.system.service.AdminConfigService;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class EmailVerificationService {

    private static final long DEFAULT_EXPIRE_SECONDS = 300;
    private static final long MIN_SEND_INTERVAL_SECONDS = 60;

    private final AdminConfigService adminConfigService;
    private final SmtpMailSender smtpMailSender;
    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<String, VerificationCode> codes = new ConcurrentHashMap<>();

    public EmailVerificationService(AdminConfigService adminConfigService, SmtpMailSender smtpMailSender) {
        this.adminConfigService = adminConfigService;
        this.smtpMailSender = smtpMailSender;
    }

    public ApiResponse<Void> sendSignupCode(String email) {
        String normalizedEmail = normalizeEmail(email);
        Map<String, Object> config = adminConfigService.getAdminConfig();
        if (!Boolean.TRUE.equals(config.get("EMAIL_VERIFICATION_ENABLED"))) {
            throw new BusinessException("邮箱验证码未启用，请先在管理员设置中配置发送邮箱");
        }

        VerificationCode existing = codes.get(normalizedEmail);
        long now = Instant.now().getEpochSecond();
        if (existing != null && now - existing.lastSentAt() < MIN_SEND_INTERVAL_SECONDS) {
            throw new BusinessException("验证码发送过于频繁，请稍后再试");
        }

        String code = generateCode();
        long expiresAt = now + positiveLong(config.get("EMAIL_VERIFICATION_EXPIRE_SECONDS"), DEFAULT_EXPIRE_SECONDS);
        codes.put(normalizedEmail, new VerificationCode(code, expiresAt, now));

        String appName = adminConfigService.getAppName();
        smtpMailSender.send(
                smtpConfig(config),
                normalizedEmail,
                appName + " 注册验证码",
                "你的 " + appName + " 注册验证码是：" + code + "\n\n验证码将在 "
                        + Math.max(1, (expiresAt - now) / 60)
                        + " 分钟内有效。若非本人操作，请忽略这封邮件。"
        );
        return ApiResponse.success();
    }

    public void verifySignupCode(String email, String code) {
        String normalizedEmail = normalizeEmail(email);
        if (!StringUtils.hasText(code)) {
            throw new BusinessException("请输入邮箱验证码");
        }

        VerificationCode record = codes.get(normalizedEmail);
        long now = Instant.now().getEpochSecond();
        if (record == null) {
            throw new BusinessException("请先获取邮箱验证码");
        }
        if (record.expiresAt() < now) {
            codes.remove(normalizedEmail);
            throw new BusinessException("邮箱验证码已过期，请重新获取");
        }
        if (!record.code().equals(code.trim())) {
            throw new BusinessException("邮箱验证码错误");
        }
        codes.remove(normalizedEmail);
    }

    private SmtpConfig smtpConfig(Map<String, Object> config) {
        return new SmtpConfig(
                stringValue(config.get("SMTP_HOST")),
                intValue(config.get("SMTP_PORT"), Boolean.TRUE.equals(config.get("SMTP_SSL")) ? 465 : 587),
                stringValue(config.get("SMTP_USERNAME")),
                stringValue(config.get("SMTP_PASSWORD")),
                stringValue(config.get("SMTP_FROM_ADDRESS")),
                stringValue(config.get("SMTP_FROM_NAME")),
                Boolean.TRUE.equals(config.get("SMTP_SSL")),
                Boolean.TRUE.equals(config.get("SMTP_STARTTLS"))
        );
    }

    private String normalizeEmail(String email) {
        if (!StringUtils.hasText(email)) {
            throw new BusinessException("邮箱不能为空");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String generateCode() {
        return String.format("%06d", secureRandom.nextInt(1_000_000));
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private int intValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private long positiveLong(Object value, long fallback) {
        if (value instanceof Number number && number.longValue() > 0) {
            return number.longValue();
        }
        try {
            long parsed = Long.parseLong(String.valueOf(value).trim());
            return parsed > 0 ? parsed : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private record VerificationCode(String code, long expiresAt, long lastSentAt) {
    }
}
