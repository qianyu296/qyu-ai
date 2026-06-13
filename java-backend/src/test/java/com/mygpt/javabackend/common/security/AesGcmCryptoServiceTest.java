package com.mygpt.javabackend.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;

/**
 * 校验 AES-256-GCM 加密服务的往返、信封格式、明文兼容与未配置密钥时的行为。
 */
class AesGcmCryptoServiceTest {

    // 固定 32 字节密钥的 Base64，便于断言确定性行为。
    private static final String KEY = Base64.getEncoder()
            .encodeToString("qyu-ai-dev-encryption-key-32byte".getBytes(StandardCharsets.UTF_8));

    @Test
    void encryptThenDecryptReturnsOriginal() {
        AesGcmCryptoService service = new AesGcmCryptoService(KEY);
        String plain = "sk-1234567890abcdefghijklmnopqrstuvwxyz";

        String encrypted = service.encrypt(plain);

        assertTrue(encrypted.startsWith("enc:v1:"));
        assertNotEquals(plain, encrypted);
        assertEquals(plain, service.decrypt(encrypted));
    }

    @Test
    void encryptProducesDifferentCiphertextEachCall() {
        AesGcmCryptoService service = new AesGcmCryptoService(KEY);
        String plain = "sk-same-input";

        // 随机 IV 保证相同明文得到不同密文，但都能解回原文。
        String first = service.encrypt(plain);
        String second = service.encrypt(plain);

        assertNotEquals(first, second);
        assertEquals(plain, service.decrypt(first));
        assertEquals(plain, service.decrypt(second));
    }

    @Test
    void encryptIsIdempotentForAlreadyEncryptedValue() {
        AesGcmCryptoService service = new AesGcmCryptoService(KEY);
        String encrypted = service.encrypt("sk-once");

        assertEquals(encrypted, service.encrypt(encrypted));
    }

    @Test
    void decryptPassesThroughPlaintext() {
        AesGcmCryptoService service = new AesGcmCryptoService(KEY);

        // 历史明文不带信封前缀，应原样返回。
        assertEquals("sk-legacy-plaintext", service.decrypt("sk-legacy-plaintext"));
    }

    @Test
    void nullValuesPassThrough() {
        AesGcmCryptoService service = new AesGcmCryptoService(KEY);

        assertNull(service.encrypt(null));
        assertNull(service.decrypt(null));
    }

    @Test
    void disabledWhenKeyMissingAndPassesThrough() {
        AesGcmCryptoService service = new AesGcmCryptoService("");

        assertFalse(service.isEnabled());
        assertEquals("sk-plain", service.encrypt("sk-plain"));
        assertEquals("sk-plain", service.decrypt("sk-plain"));
    }

    @Test
    void disabledServiceCannotDecryptCiphertext() {
        String encrypted = new AesGcmCryptoService(KEY).encrypt("sk-secret");
        AesGcmCryptoService disabled = new AesGcmCryptoService("");

        // 库里已是密文但本进程没密钥时，应抛错而不是把密文当明文返回。
        assertThrows(IllegalStateException.class, () -> disabled.decrypt(encrypted));
    }

    @Test
    void rejectsKeyWithWrongLength() {
        String shortKey = Base64.getEncoder().encodeToString("too-short".getBytes(StandardCharsets.UTF_8));

        assertThrows(IllegalStateException.class, () -> new AesGcmCryptoService(shortKey));
    }
}
