package com.mygpt.javabackend.rag.controller;

import java.util.List;

import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.file.dto.FileItemResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeAccessUpdateRequest;
import com.mygpt.javabackend.rag.dto.KnowledgeChunkItemResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeCreateRequest;
import com.mygpt.javabackend.rag.dto.KnowledgeFileItemResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeFileRequest;
import com.mygpt.javabackend.rag.dto.KnowledgeGraphResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeOperationResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeRelationRequest;
import com.mygpt.javabackend.rag.dto.KnowledgeRelationResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeResponse;
import com.mygpt.javabackend.rag.dto.KnowledgeUpdateRequest;
import com.mygpt.javabackend.rag.service.KnowledgeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 提供第二阶段知识库管理接口。
 * 当前先落地最小可用闭环：知识库主记录、文件绑定和基础查询。
 */
@RestController
@RequestMapping("/api/v1/knowledge")
@Tag(name = "知识库接口", description = "知识库、知识文件以及索引重建相关接口")
public class KnowledgeController {

    private final KnowledgeService knowledgeService;

    public KnowledgeController(KnowledgeService knowledgeService) {
        this.knowledgeService = knowledgeService;
    }

    /**
     * 创建知识库。
     */
    @PostMapping("/create")
    @Operation(summary = "创建知识库")
    public KnowledgeResponse createKnowledge(@Valid @RequestBody KnowledgeCreateRequest request) {
        return knowledgeService.createKnowledge(currentPrincipal().getId(), request);
    }

    /**
     * 返回当前用户知识库列表。
     */
    @GetMapping({"", "/"})
    @Operation(summary = "获取知识库列表")
    public List<KnowledgeResponse> getKnowledgeList(@RequestParam(value = "page", required = false) Integer page) {
        return knowledgeService.getKnowledgeList(currentPrincipal().getId(), page);
    }

    /**
     * 按名称或描述搜索知识库。
     */
    @GetMapping("/search")
    @Operation(summary = "搜索知识库")
    public List<KnowledgeResponse> searchKnowledge(
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "view_option", required = false) String viewOption
    ) {
        return knowledgeService.searchKnowledge(currentPrincipal().getId(), query, page);
    }

    /**
     * 搜索当前用户知识库中的文件。
     */
    @GetMapping("/search/files")
    @Operation(summary = "搜索知识库文件")
    public List<KnowledgeFileItemResponse> searchKnowledgeFiles(
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "page", required = false) Integer page
    ) {
        return knowledgeService.searchKnowledgeFiles(currentPrincipal().getId(), query, page);
    }

    /**
     * 获取单个知识库详情。
     */
    @GetMapping("/{id}")
    @Operation(summary = "获取知识库详情")
    public KnowledgeResponse getKnowledgeById(@PathVariable("id") String knowledgeId) {
        return knowledgeService.getKnowledgeById(currentPrincipal().getId(), knowledgeId);
    }

    /**
     * 获取知识库文件列表。
     */
    @GetMapping("/{id}/files")
    @Operation(summary = "获取知识库文件列表")
    public List<KnowledgeFileItemResponse> getKnowledgeFiles(
            @PathVariable("id") String knowledgeId,
            @RequestParam(value = "page", required = false) Integer page
    ) {
        return knowledgeService.getKnowledgeFiles(currentPrincipal().getId(), knowledgeId, page);
    }

    /**
     * 获取当前用户可添加到该知识库的已有上传文件。
     */
    @GetMapping("/{id}/available-files")
    @Operation(summary = "获取可添加到知识库的当前用户文件")
    public List<FileItemResponse> getAttachableFiles(@PathVariable("id") String knowledgeId) {
        return knowledgeService.getAttachableFiles(currentPrincipal().getId(), knowledgeId);
    }

    /**
     * 获取知识库分块预览。
     */
    @GetMapping("/{id}/chunks")
    @Operation(summary = "获取知识库分块预览")
    public List<KnowledgeChunkItemResponse> getKnowledgeChunks(
            @PathVariable("id") String knowledgeId,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "page_size", required = false) Integer pageSize
    ) {
        return knowledgeService.getKnowledgeChunks(currentPrincipal().getId(), knowledgeId, page, pageSize);
    }

    /**
     * 获取知识库图谱数据，供前端 AntV G6 展示知识库、文件和分块关系。
     */
    @GetMapping("/{id}/graph")
    @Operation(summary = "获取知识库图谱")
    public KnowledgeGraphResponse getKnowledgeGraph(
            @PathVariable("id") String knowledgeId,
            @RequestParam(value = "chunk_limit", required = false) Integer chunkLimit
    ) {
        return knowledgeService.getKnowledgeGraph(currentPrincipal(), knowledgeId, chunkLimit);
    }

    /**
     * 获取知识库人工维护的图谱关系。
     */
    @GetMapping("/{id}/relations")
    @Operation(summary = "获取知识库人工关系")
    public List<KnowledgeRelationResponse> getKnowledgeRelations(@PathVariable("id") String knowledgeId) {
        return knowledgeService.getKnowledgeRelations(currentPrincipal(), knowledgeId);
    }

    /**
     * 新增一条知识节点人工关系。
     */
    @PostMapping("/{id}/relations")
    @Operation(summary = "新增知识库人工关系")
    public KnowledgeRelationResponse createKnowledgeRelation(
            @PathVariable("id") String knowledgeId,
            @Valid @RequestBody KnowledgeRelationRequest request
    ) {
        return knowledgeService.createKnowledgeRelation(currentPrincipal(), knowledgeId, request);
    }

    /**
     * 删除知识节点人工关系。
     */
    @DeleteMapping("/{id}/relations/{relationId}")
    @Operation(summary = "删除知识库人工关系")
    public KnowledgeOperationResponse deleteKnowledgeRelation(
            @PathVariable("id") String knowledgeId,
            @PathVariable("relationId") String relationId
    ) {
        return knowledgeService.deleteKnowledgeRelation(currentPrincipal(), knowledgeId, relationId);
    }

    /**
     * 更新知识库基础信息。
     */
    @PostMapping("/{id}/update")
    @Operation(summary = "更新知识库")
    public KnowledgeResponse updateKnowledge(
            @PathVariable("id") String knowledgeId,
            @Valid @RequestBody KnowledgeUpdateRequest request
    ) {
        return knowledgeService.updateKnowledge(currentPrincipal().getId(), knowledgeId, request);
    }

    /**
     * 更新知识库权限配置。
     */
    @PostMapping("/{id}/access/update")
    @Operation(summary = "更新知识库权限")
    public KnowledgeResponse updateKnowledgeAccess(
            @PathVariable("id") String knowledgeId,
            @RequestBody KnowledgeAccessUpdateRequest request
    ) {
        return knowledgeService.updateKnowledgeAccess(currentPrincipal().getId(), knowledgeId, request);
    }

    /**
     * 向知识库添加文件。
     */
    @PostMapping("/{id}/file/add")
    @Operation(summary = "向知识库添加文件")
    public KnowledgeOperationResponse addFile(
            @PathVariable("id") String knowledgeId,
            @Valid @RequestBody KnowledgeFileRequest request
    ) {
        return knowledgeService.addFile(currentPrincipal().getId(), knowledgeId, request);
    }

    /**
     * 更新知识库文件关系。
     */
    @PostMapping("/{id}/file/update")
    @Operation(summary = "重建单个知识文件索引")
    public KnowledgeOperationResponse updateFile(
            @PathVariable("id") String knowledgeId,
            @Valid @RequestBody KnowledgeFileRequest request
    ) {
        return knowledgeService.updateFile(currentPrincipal().getId(), knowledgeId, request);
    }

    /**
     * 从知识库移除文件。
     */
    @PostMapping("/{id}/file/remove")
    @Operation(summary = "从知识库移除文件")
    public KnowledgeOperationResponse removeFile(
            @PathVariable("id") String knowledgeId,
            @Valid @RequestBody KnowledgeFileRequest request
    ) {
        return knowledgeService.removeFile(currentPrincipal().getId(), knowledgeId, request);
    }

    /**
     * 重置知识库索引。
     */
    @PostMapping("/{id}/reset")
    @Operation(summary = "重置知识库索引")
    public KnowledgeOperationResponse resetKnowledge(@PathVariable("id") String knowledgeId) {
        return knowledgeService.resetKnowledge(currentPrincipal().getId(), knowledgeId);
    }

    /**
     * 重建知识库索引。
     */
    @PostMapping("/{id}/reindex")
    @Operation(summary = "重建知识库索引")
    public KnowledgeOperationResponse reindexKnowledge(@PathVariable("id") String knowledgeId) {
        return knowledgeService.reindexKnowledge(currentPrincipal().getId(), knowledgeId);
    }

    /**
     * 删除知识库。
     */
    @DeleteMapping("/{id}/delete")
    @Operation(summary = "删除知识库")
    public KnowledgeOperationResponse deleteKnowledge(@PathVariable("id") String knowledgeId) {
        return knowledgeService.deleteKnowledge(currentPrincipal().getId(), knowledgeId);
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }
}
