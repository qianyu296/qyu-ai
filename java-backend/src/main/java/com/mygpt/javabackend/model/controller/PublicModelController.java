package com.mygpt.javabackend.model.controller;

import com.mygpt.javabackend.model.dto.BaseModelItemResponse;
import com.mygpt.javabackend.model.dto.ModelItemResponse;
import com.mygpt.javabackend.model.dto.ModelListResponse;
import com.mygpt.javabackend.model.service.ModelQueryService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供第一阶段模型公开查询接口。
 */
@RestController
public class PublicModelController {

    private final ModelQueryService modelQueryService;

    public PublicModelController(ModelQueryService modelQueryService) {
        this.modelQueryService = modelQueryService;
    }

    /**
     * 返回前台模型列表，供前端模型选择器直接读取。
     */
    @GetMapping("/api/models")
    public ModelListResponse<ModelItemResponse> getModels() {
        return modelQueryService.getModels();
    }

    /**
     * 返回基础模型列表，供模型管理页选择 base model 使用。
     */
    @GetMapping("/api/models/base")
    public ModelListResponse<BaseModelItemResponse> getBaseModels() {
        return modelQueryService.getBaseModels();
    }

    /**
     * 返回模型头像图片或头像地址重定向结果。
     */
    @GetMapping("/api/v1/models/model/profile/image")
    public ResponseEntity<?> getModelProfileImage(@RequestParam("id") String modelId) {
        return modelQueryService.getModelProfileImage(modelId);
    }
}
