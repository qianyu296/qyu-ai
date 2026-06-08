package com.mygpt.javabackend.file.controller;

import java.util.List;
import java.util.Map;

import com.mygpt.javabackend.common.exception.UnauthorizedException;
import com.mygpt.javabackend.common.security.UserPrincipal;
import com.mygpt.javabackend.file.dto.FileItemResponse;
import com.mygpt.javabackend.file.dto.FileOperationResponse;
import com.mygpt.javabackend.file.dto.FileProcessStatusResponse;
import com.mygpt.javabackend.file.dto.FileUploadResponse;
import com.mygpt.javabackend.file.dto.UpdateFileContentRequest;
import com.mygpt.javabackend.file.service.FileService;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 提供第一阶段文件上传、元数据查询、内容读取和状态查询接口。
 */
@RestController
@RequestMapping("/api/v1/files")
public class FileController {

    private final FileService fileService;

    public FileController(FileService fileService) {
        this.fileService = fileService;
    }

    /**
     * 上传文件。
     * 当前会先持久化本地文件，再返回 file_id 给前端继续查询处理状态。
     */
    @PostMapping({"", "/"})
    public FileUploadResponse uploadFile(
            @RequestPart("file") MultipartFile file,
            @RequestPart(value = "metadata", required = false) String metadata,
            @RequestParam(value = "process", required = false) Boolean process
    ) {
        return fileService.uploadFile(currentPrincipal().getId(), file, metadata, process);
    }

    /**
     * 查询单个文件元数据。
     */
    @GetMapping("/{id}")
    public FileItemResponse getFileById(@PathVariable("id") String fileId) {
        return fileService.getFileById(currentPrincipal().getId(), fileId);
    }

    /**
     * 返回文件原始内容。
     * 该接口兼容浏览器直接访问，因此不强制从当前登录态取用户。
     */
    @GetMapping("/{id}/content")
    public org.springframework.http.ResponseEntity<Resource> getFileContent(@PathVariable("id") String fileId) {
        return fileService.getFileContent(fileId);
    }

    /**
     * 查询文件处理状态。
     * 当前既支持普通 JSON，也支持前端需要的 SSE 流式模式。
     */
    @GetMapping("/{id}/process/status")
    public Object getFileProcessStatus(
            @PathVariable("id") String fileId,
            @RequestParam(value = "stream", required = false) Boolean stream
    ) {
        if (Boolean.TRUE.equals(stream)) {
            return fileService.streamFileProcessStatus(currentPrincipal().getId(), fileId);
        }
        return fileService.getFileProcessStatus(currentPrincipal().getId(), fileId);
    }

    /**
     * 返回当前用户的文件列表。
     */
    @GetMapping({"", "/"})
    public List<FileItemResponse> getFiles() {
        return fileService.getFiles(currentPrincipal().getId());
    }

    /**
     * 按文件名搜索当前用户文件。
     */
    @GetMapping("/search")
    public List<FileItemResponse> searchFiles(
            @RequestParam(value = "filename", required = false) String filename,
            @RequestParam(value = "skip", required = false) Integer skip,
            @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return fileService.searchFiles(currentPrincipal().getId(), filename, skip, limit);
    }

    /**
     * 更新文件的文本内容。
     * 第一阶段这里主要更新 extracted_text，供后续知识库或检索逻辑复用。
     */
    @PostMapping("/{id}/data/content/update")
    public FileOperationResponse updateFileContent(
            @PathVariable("id") String fileId,
            @Valid @RequestBody UpdateFileContentRequest request
    ) {
        return fileService.updateFileContent(currentPrincipal().getId(), fileId, request.getContent());
    }

    /**
     * 删除单个文件。
     */
    @DeleteMapping("/{id}")
    public FileOperationResponse deleteFileById(@PathVariable("id") String fileId) {
        return fileService.deleteFileById(currentPrincipal().getId(), fileId);
    }

    /**
     * 删除当前用户全部文件。
     */
    @DeleteMapping("/all")
    public FileOperationResponse deleteAllFiles() {
        return fileService.deleteAllFiles(currentPrincipal().getId());
    }

    /**
     * 返回当前上传目录。
     */
    @PostMapping("/upload/dir")
    public Map<String, String> uploadDir() {
        return fileService.uploadDir();
    }

    private UserPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            throw new UnauthorizedException("未登录");
        }
        return principal;
    }
}
