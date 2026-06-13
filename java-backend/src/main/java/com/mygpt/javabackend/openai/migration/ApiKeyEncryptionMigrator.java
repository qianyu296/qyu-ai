package com.mygpt.javabackend.openai.migration;

import java.util.List;

import com.mygpt.javabackend.common.security.AesGcmCryptoService;
import com.mygpt.javabackend.openai.entity.OpenAiUpstream;
import com.mygpt.javabackend.openai.repository.OpenAiUpstreamRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 启动时把历史明文 {@code openai_upstream.api_key} 重写为加密格式。
 *
 * <p>仅在加密已启用（密钥已配置）时执行；逐行检测原始值，遇到未加密的明文 key 时
 * 调用 {@code updateApiKeyById} 重写——写入路径经 EncryptedStringTypeHandler 加密。
 * 已是 {@code enc:v1:} 信封或空值的行跳过，可安全重复运行（幂等）。
 */
@Component
public class ApiKeyEncryptionMigrator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyEncryptionMigrator.class);

    private final OpenAiUpstreamRepository repository;
    private final AesGcmCryptoService cryptoService;

    public ApiKeyEncryptionMigrator(OpenAiUpstreamRepository repository, AesGcmCryptoService cryptoService) {
        this.repository = repository;
        this.cryptoService = cryptoService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!cryptoService.isEnabled()) {
            // 未配置密钥时不迁移，避免把明文当密文处理；保持现状由 WARN 日志提示。
            return;
        }
        try {
            repository.ensureTable();
            List<OpenAiUpstream> rows = repository.findRawApiKeys();
            int migrated = 0;
            for (OpenAiUpstream row : rows) {
                String rawKey = row.getApiKey();
                if (!StringUtils.hasText(rawKey) || cryptoService.isEncrypted(rawKey)) {
                    continue;
                }
                repository.updateApiKeyById(row.getId(), rawKey);
                migrated++;
            }
            if (migrated > 0) {
                log.info("已将 {} 条上游渠道的明文 API Key 迁移为加密存储", migrated);
            }
        } catch (Exception ex) {
            // 迁移失败不应阻断应用启动；记录后由运维介入处理。
            log.error("上游 API Key 加密迁移执行失败：{}", ex.getMessage(), ex);
        }
    }
}
