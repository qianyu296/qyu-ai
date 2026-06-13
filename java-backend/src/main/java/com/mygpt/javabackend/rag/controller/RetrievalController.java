package com.mygpt.javabackend.rag.controller;

import java.util.List;

import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.rag.dto.EmbeddingConnectionTestRequest;
import com.mygpt.javabackend.rag.dto.EmbeddingConnectionTestResponse;
import com.mygpt.javabackend.rag.dto.RetrievalConfigResponse;
import com.mygpt.javabackend.rag.dto.RetrievalDebugQueryRequest;
import com.mygpt.javabackend.rag.dto.RetrievalDebugQueryResponse;
import com.mygpt.javabackend.rag.dto.RetrievalEmbeddingConfigResponse;
import com.mygpt.javabackend.rag.dto.RetrievalQueryCollectionRequest;
import com.mygpt.javabackend.rag.dto.RetrievalQueryDocRequest;
import com.mygpt.javabackend.rag.dto.RetrievalQueryResultItemResponse;
import com.mygpt.javabackend.rag.dto.RetrievalQuerySettingsResponse;
import com.mygpt.javabackend.rag.dto.RetrievalRerankingConfigResponse;
import com.mygpt.javabackend.rag.dto.UpdateRetrievalConfigRequest;
import com.mygpt.javabackend.rag.dto.UpdateRetrievalEmbeddingConfigRequest;
import com.mygpt.javabackend.rag.dto.UpdateRetrievalQuerySettingsRequest;
import com.mygpt.javabackend.rag.dto.UpdateRetrievalRerankingConfigRequest;
import com.mygpt.javabackend.rag.service.RetrievalConfigService;
import com.mygpt.javabackend.rag.service.RetrievalDiagnosticsService;
import com.mygpt.javabackend.rag.service.RetrievalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供第二阶段检索配置与简化检索接口。
 */
@RestController
@RequestMapping("/api/v1/retrieval")
@Tag(name = "知识检索接口", description = "RAG 检索配置、Embedding 连接测试以及知识库检索接口")
public class RetrievalController {

    private final RetrievalConfigService retrievalConfigService;
    private final RetrievalService retrievalService;
    private final RetrievalDiagnosticsService retrievalDiagnosticsService;

    public RetrievalController(
            RetrievalConfigService retrievalConfigService,
            RetrievalService retrievalService,
            RetrievalDiagnosticsService retrievalDiagnosticsService
    ) {
        this.retrievalConfigService = retrievalConfigService;
        this.retrievalService = retrievalService;
        this.retrievalDiagnosticsService = retrievalDiagnosticsService;
    }

    /**
     * 返回检索基础配置。
     */
    @GetMapping("/config")
    @Operation(summary = "获取检索基础配置")
    public RetrievalConfigResponse getRetrievalConfig() {
        return retrievalConfigService.getRetrievalConfig();
    }

    /**
     * 更新检索基础配置。
     */
    @PostMapping("/config/update")
    @Operation(summary = "更新检索基础配置")
    public RetrievalConfigResponse updateRetrievalConfig(@RequestBody UpdateRetrievalConfigRequest request) {
        return retrievalConfigService.updateRetrievalConfig(request);
    }

    /**
     * 返回 query settings。
     */
    @GetMapping("/query/settings")
    @Operation(summary = "获取检索查询设置")
    public RetrievalQuerySettingsResponse getQuerySettings() {
        return retrievalConfigService.getQuerySettings();
    }

    /**
     * 更新 query settings。
     */
    @PostMapping("/query/settings/update")
    @Operation(summary = "更新检索查询设置")
    public RetrievalQuerySettingsResponse updateQuerySettings(@RequestBody UpdateRetrievalQuerySettingsRequest request) {
        return retrievalConfigService.updateQuerySettings(request);
    }

    /**
     * 返回 Embedding 配置。
     */
    @GetMapping("/embedding")
    @Operation(summary = "获取 Embedding 配置")
    public RetrievalEmbeddingConfigResponse getEmbeddingConfig() {
        return retrievalConfigService.getEmbeddingConfig();
    }

    /**
     * 更新 Embedding 配置。
     */
    @PostMapping("/embedding/update")
    @Operation(summary = "更新 Embedding 配置")
    public RetrievalEmbeddingConfigResponse updateEmbeddingConfig(
            @RequestBody UpdateRetrievalEmbeddingConfigRequest request
    ) {
        return retrievalConfigService.updateEmbeddingConfig(request);
    }

    /**
     * 测试当前 Embedding 配置连通性。
     */
    @PostMapping("/embedding/test")
    @Operation(summary = "测试 Embedding 连接")
    public EmbeddingConnectionTestResponse testEmbeddingConnection(
            @RequestBody EmbeddingConnectionTestRequest request
    ) {
        return retrievalDiagnosticsService.testEmbeddingConnection(request);
    }

    /**
     * 返回重排配置。
     */
    @GetMapping("/reranking")
    @Operation(summary = "获取重排配置")
    public RetrievalRerankingConfigResponse getRerankingConfig() {
        return retrievalConfigService.getRerankingConfig();
    }

    /**
     * 更新重排配置。
     */
    @PostMapping("/reranking/update")
    @Operation(summary = "更新重排配置")
    public RetrievalRerankingConfigResponse updateRerankingConfig(
            @RequestBody UpdateRetrievalRerankingConfigRequest request
    ) {
        return retrievalConfigService.updateRerankingConfig(request);
    }

    /**
     * 在单知识库中执行简化检索。
     */
    @PostMapping("/query/doc")
    @Operation(summary = "单知识库检索")
    public List<RetrievalQueryResultItemResponse> queryDoc(@Valid @RequestBody RetrievalQueryDocRequest request) {
        return retrievalService.queryDoc(currentPrincipal().getId(), request);
    }

    /**
     * 在多个知识库中执行简化检索。
     */
    @PostMapping("/query/collection")
    @Operation(summary = "多知识库检索")
    public List<RetrievalQueryResultItemResponse> queryCollection(
            @Valid @RequestBody RetrievalQueryCollectionRequest request
    ) {
        return retrievalService.queryCollection(currentPrincipal().getId(), request);
    }

    /**
     * 调试单知识库检索结果。
     */
    @PostMapping("/query/debug")
    @Operation(summary = "知识库检索调试")
    public RetrievalDebugQueryResponse debugQuery(@Valid @RequestBody RetrievalDebugQueryRequest request) {
        return retrievalService.debugQuery(currentPrincipal().getId(), request);
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }
}
