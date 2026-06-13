package com.mygpt.javabackend.common.security;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 提供敏感字段的对称加密能力（AES-256-GCM），用于上游 API Key 等明文凭证的落库加密。
 *
 * <p>密文格式为 {@code enc:v1:<base64(iv ‖ ciphertextWithTag)>}：
 * 前缀用于区分历史明文与新密文，便于平滑迁移与解密时识别。
 * IV 每次随机 12 字节，GCM 认证标签 128 bit，密钥从配置 {@code app.security.encryption-key}
 * 读取（Base64 编码的 32 字节，即 AES-256）。
 *
 * <p>当密钥未配置时退化为透传（不加密、不解密），仅在启动时打印 WARN。
 * 生产环境必须通过 {@code APP_SECURITY_ENCRYPTION_KEY} 配置真实密钥，否则凭证仍以明文落库。
 */
@Component
public class AesGcmCryptoService {

    private static final Logger log = LoggerFactory.getLogger(AesGcmCryptoService.class);

    /** 密文前缀 + 版本号，解密时据此识别是否为本服务产出的密文。 */
    static final String ENVELOPE_PREFIX = "enc:v1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int GCM_TAG_LENGTH_BITS = 128;
    private static final int AES_256_KEY_BYTES = 32;

    private final SecureRandom secureRandom = new SecureRandom();
    private final SecretKeySpec keySpec;
    private final boolean enabled;

    public AesGcmCryptoService(@Value("${app.security.encryption-key:}") String base64Key) {
        if (!StringUtils.hasText(base64Key)) {
            this.keySpec = null;
            this.enabled = false;
            log.warn("app.security.encryption-key 未配置，敏感字段（如上游 API Key）将以明文落库。"
                    + "生产环境请通过 APP_SECURITY_ENCRYPTION_KEY 设置 Base64 编码的 32 字节密钥。");
            return;
        }

        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("app.security.encryption-key 不是合法的 Base64 字符串", ex);
        }
        if (keyBytes.length != AES_256_KEY_BYTES) {
            throw new IllegalStateException(
                    "app.security.encryption-key 解码后必须为 32 字节（AES-256），当前为 " + keyBytes.length + " 字节");
        }
        this.keySpec = new SecretKeySpec(keyBytes, "AES");
        this.enabled = true;
    }

    /** 是否已启用真实加密（密钥已正确配置）。 */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 加密明文，返回 {@code enc:v1:} 信封格式密文。
     * 入参为 null 原样返回；未启用加密时透传原文；已是本服务密文时不重复加密。
     */
    public String encrypt(String plaintext) {
        if (plaintext == null || !enabled || isEncrypted(plaintext)) {
            return plaintext;
        }
        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            // 把 IV 拼到密文前面一起 Base64，解密时先取出前 12 字节作为 IV。
            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);
            return ENVELOPE_PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (Exception ex) {
            throw new IllegalStateException("敏感字段加密失败", ex);
        }
    }

    /**
     * 解密密文。仅当入参为本服务的 {@code enc:v1:} 信封格式时才解密，
     * 否则原样返回（兼容历史明文与未启用加密的场景）。
     */
    public String decrypt(String stored) {
        if (stored == null || !isEncrypted(stored)) {
            return stored;
        }
        if (!enabled) {
            // 库中已是密文但本进程未配置密钥，无法解密，抛错避免把密文当明文转发给上游。
            throw new IllegalStateException("检测到加密的敏感字段，但 app.security.encryption-key 未配置，无法解密");
        }
        try {
            byte[] combined = Base64.getDecoder().decode(stored.substring(ENVELOPE_PREFIX.length()));
            byte[] iv = new byte[IV_LENGTH_BYTES];
            byte[] ciphertext = new byte[combined.length - IV_LENGTH_BYTES];
            System.arraycopy(combined, 0, iv, 0, IV_LENGTH_BYTES);
            System.arraycopy(combined, IV_LENGTH_BYTES, ciphertext, 0, ciphertext.length);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception ex) {
            throw new IllegalStateException("敏感字段解密失败", ex);
        }
    }

    /** 判断给定值是否为本服务产出的密文信封。 */
    public boolean isEncrypted(String value) {
        return value != null && value.startsWith(ENVELOPE_PREFIX);
    }
}
