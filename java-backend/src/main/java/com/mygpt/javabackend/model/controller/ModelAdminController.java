package com.mygpt.javabackend.model.controller;

import java.util.List;

import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.AuthorizationService;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.model.dto.CreateModelRequest;
import com.mygpt.javabackend.model.dto.DeleteModelRequest;
import com.mygpt.javabackend.model.dto.ModelAdminListItemResponse;
import com.mygpt.javabackend.model.dto.ModelAdminResponse;
import com.mygpt.javabackend.model.dto.ModelOperationResponse;
import com.mygpt.javabackend.model.dto.ModelToggleResponse;
import com.mygpt.javabackend.model.dto.UpdateModelAccessRequest;
import com.mygpt.javabackend.model.dto.UpdateModelRequest;
import com.mygpt.javabackend.model.service.ModelAdminService;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供第二阶段后台模型管理接口。
 * 当前先约束为管理员可访问，避免普通用户直接改动平台模型配置。
 */
@RestController
@RequestMapping("/api/v1/models")
public class ModelAdminController {

    private final ModelAdminService modelAdminService;
    private final AuthorizationService authorizationService;

    public ModelAdminController(
            ModelAdminService modelAdminService,
            AuthorizationService authorizationService
    ) {
        this.modelAdminService = modelAdminService;
        this.authorizationService = authorizationService;
    }

    /**
     * 返回后台模型列表。
     */
    @GetMapping("/list")
    public List<ModelAdminListItemResponse> getModelList(
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "view_option", required = false) String viewOption,
            @RequestParam(value = "tag", required = false) String tag,
            @RequestParam(value = "order_by", required = false) String orderBy,
            @RequestParam(value = "direction", required = false) String direction,
            @RequestParam(value = "page", required = false) Integer page
    ) {
        requireAdmin();
        return modelAdminService.getModelList(query, viewOption, tag, orderBy, direction, page);
    }

    /**
     * 返回模型标签列表。
     */
    @GetMapping("/tags")
    public List<String> getModelTags() {
        requireAdmin();
        return modelAdminService.getModelTags();
    }

    /**
     * 创建模型配置。
     */
    @PostMapping("/create")
    public ModelAdminResponse createModel(@RequestBody CreateModelRequest request) {
        requireAdmin();
        return modelAdminService.createModel(request);
    }

    /**
     * 返回单个模型完整配置。
     */
    @GetMapping("/model")
    public ModelAdminResponse getModel(@RequestParam("id") String modelId) {
        requireAdmin();
        return modelAdminService.getModel(modelId);
    }

    /**
     * 更新模型主体配置。
     */
    @PostMapping("/model/update")
    public ModelAdminResponse updateModel(@RequestBody UpdateModelRequest request) {
        requireAdmin();
        return modelAdminService.updateModel(request);
    }

    /**
     * 单独更新模型访问授权配置。
     */
    @PostMapping("/model/access/update")
    public ModelAdminResponse updateModelAccess(@RequestBody UpdateModelAccessRequest request) {
        requireAdmin();
        return modelAdminService.updateModelAccess(request);
    }

    /**
     * 切换模型启用状态。
     */
    @PostMapping("/model/toggle")
    public ModelToggleResponse toggleModel(@RequestParam("id") String modelId) {
        requireAdmin();
        return modelAdminService.toggleModel(modelId);
    }

    /**
     * 逻辑删除单个模型。
     */
    @PostMapping("/model/delete")
    public ModelOperationResponse deleteModel(@RequestBody DeleteModelRequest request) {
        requireAdmin();
        return modelAdminService.deleteModel(request.getId());
    }

    /**
     * 逻辑删除全部模型配置。
     */
    @DeleteMapping("/delete/all")
    public ModelOperationResponse deleteAllModels() {
        requireAdmin();
        return modelAdminService.deleteAllModels();
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }

    /**
     * 后台模型管理属于平台配置权限，统一交给权限服务判断，避免散落角色字符串。
     */
    private void requireAdmin() {
        authorizationService.requirePermission(currentPrincipal(), "admin:access");
    }
}
