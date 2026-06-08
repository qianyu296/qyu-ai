package com.mygpt.javabackend.openai.controller;

import java.util.Map;

import com.mygpt.javabackend.openai.dto.OpenAiConfigResponse;
import com.mygpt.javabackend.openai.dto.OpenAiConfigUpdateRequest;
import com.mygpt.javabackend.openai.dto.OpenAiKeysResponse;
import com.mygpt.javabackend.openai.dto.OpenAiKeysUpdateRequest;
import com.mygpt.javabackend.openai.dto.OpenAiUpstreamItem;
import com.mygpt.javabackend.openai.dto.OpenAiUrlsResponse;
import com.mygpt.javabackend.openai.dto.OpenAiUrlsUpdateRequest;
import com.mygpt.javabackend.openai.dto.OpenAiVerifyRequest;
import com.mygpt.javabackend.openai.dto.OpenAiVerifyResponse;
import com.mygpt.javabackend.openai.service.OpenAiConfigService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供前端可直接调用的 OpenAI 兼容网关配置接口。
 * 目标是让前端填写 Base URL 和 API Key 后，后端可以立即切换到真实上游，无需手改 application.yml。
 */
@RestController
@RequestMapping("/openai")
public class OpenAiConfigController {

    private final OpenAiConfigService openAiConfigService;

    public OpenAiConfigController(OpenAiConfigService openAiConfigService) {
        this.openAiConfigService = openAiConfigService;
    }

    /**
     * 返回当前 OpenAI 兼容网关配置。
     */
    @GetMapping("/config")
    public OpenAiConfigResponse getConfig() {
        return openAiConfigService.getConfig();
    }

    /**
     * 整体更新 OpenAI 兼容网关配置。
     */
    @PostMapping("/config/update")
    public OpenAiConfigResponse updateConfig(@RequestBody OpenAiConfigUpdateRequest request) {
        return openAiConfigService.updateConfig(request);
    }

    /**
     * 返回当前 Base URL 列表。
     */
    @GetMapping("/urls")
    public OpenAiUrlsResponse getUrls() {
        return openAiConfigService.getUrls();
    }

    /**
     * 更新 Base URL 列表。
     */
    @PostMapping("/urls/update")
    public OpenAiUrlsResponse updateUrls(@RequestBody OpenAiUrlsUpdateRequest request) {
        return openAiConfigService.updateUrls(request);
    }

    /**
     * 返回当前 API Key 列表。
     */
    @GetMapping("/keys")
    public OpenAiKeysResponse getKeys() {
        return openAiConfigService.getKeys();
    }

    /**
     * 更新 API Key 列表。
     */
    @PostMapping("/keys/update")
    public OpenAiKeysResponse updateKeys(@RequestBody OpenAiKeysUpdateRequest request) {
        return openAiConfigService.updateKeys(request);
    }

    /**
     * 从默认配置的第一个上游读取模型列表。
     */
    @GetMapping("/models")
    public Map<String, Object> getModels() {
        return openAiConfigService.getModels(0);
    }

    /**
     * 从指定索引的上游读取模型列表。
     */
    @GetMapping("/models/{urlIdx}")
    public Map<String, Object> getModelsByIndex(@PathVariable("urlIdx") Integer urlIdx) {
        return openAiConfigService.getModels(urlIdx);
    }

    /**
     * 从指定 ID 的已保存上游读取模型列表。
     */
    @GetMapping("/models/upstream/{upstreamId}")
    public Map<String, Object> getModelsByUpstreamId(@PathVariable("upstreamId") String upstreamId) {
        return openAiConfigService.getModelsByUpstreamId(upstreamId);
    }

    /**
     * 使用尚未保存的渠道配置预览远端模型。
     * 渠道商新增流程需要先拉取模型再保存，因此不能依赖已存在的上游 ID。
     */
    @PostMapping("/models/preview")
    public Map<String, Object> previewModelsByUpstream(@RequestBody OpenAiUpstreamItem upstream) {
        return openAiConfigService.getModelsByUpstream(upstream);
    }

    /**
     * 校验给定 URL/Key 是否能正常访问上游模型列表。
     */
    @PostMapping("/verify")
    public OpenAiVerifyResponse verify(@RequestBody OpenAiVerifyRequest request) {
        return openAiConfigService.verify(request);
    }
}
