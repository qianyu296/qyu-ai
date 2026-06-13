package com.mygpt.javabackend.file.service;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mygpt.javabackend.common.exception.BusinessException;
import com.mygpt.javabackend.file.dto.FileItemResponse;
import com.mygpt.javabackend.file.dto.FileOperationResponse;
import com.mygpt.javabackend.file.dto.FileProcessStatusResponse;
import com.mygpt.javabackend.file.dto.FileUploadResponse;
import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.file.repository.FileRecordRepository;
import com.mygpt.javabackend.membership.service.MembershipService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 负责第一阶段文件模块的上传、查询、处理状态和内容访问逻辑。
 */
@Slf4j
@Service
public class FileService {

    private static final long CHAT_UPLOAD_MAX_BYTES = 25L * 1024L * 1024L;

    private final FileRecordRepository fileRecordRepository;
    private final FileStorageService fileStorageService;
    private final ObjectStorageService objectStorageService;
    private final FileTextExtractionService fileTextExtractionService;
    private final ObjectMapper objectMapper;
    private final MembershipService membershipService;

    public FileService(
            FileRecordRepository fileRecordRepository,
            FileStorageService fileStorageService,
            ObjectStorageService objectStorageService,
            FileTextExtractionService fileTextExtractionService,
            ObjectMapper objectMapper,
            MembershipService membershipService
    ) {
        this.fileRecordRepository = fileRecordRepository;
        this.fileStorageService = fileStorageService;
        this.objectStorageService = objectStorageService;
        this.fileTextExtractionService = fileTextExtractionService;
        this.objectMapper = objectMapper;
        this.membershipService = membershipService;
    }

    /**
     * 处理文件上传。
     * 第一阶段会先持久化原文件，再用简化规则生成处理结果，保证前端上传流程可联调。
     */
    public FileUploadResponse uploadFile(String userId, MultipartFile file, String metadata, Boolean process) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("file不能为空");
        }

        Map<String, Object> metadataJson = parseMetadata(metadata);
        if (metadataJson == null) {
            metadataJson = new LinkedHashMap<>();
        }
        validateUploadSize(file, metadataJson);
        assertKnowledgeUploadAllowed(userId, metadataJson);

        String fileId = "file_" + UUID.randomUUID().toString().replace("-", "");
        String storagePath = fileStorageService.store(file, fileId);
        ObjectStorageService.UploadResult objectUpload = uploadToObjectStorage(file, fileId);
        if (objectUpload != null) {
            metadataJson.put("object_key", objectUpload.objectKey());
            metadataJson.put("public_url", objectUpload.publicUrl());
            metadataJson.put("storage_provider", "s3");
        }
        boolean processRequested = !Boolean.FALSE.equals(process);
        long now = Instant.now().toEpochMilli();

        FileRecord fileRecord = FileRecord.builder()
                .id(fileId)
                .userId(userId)
                .filename(resolveFilename(file))
                .storageType("local")
                .storagePath(storagePath)
                .contentType(normalizeContentType(file.getContentType()))
                .size(file.getSize())
                .metadataJson(metadataJson)
                .extractedText(null)
                .processStatus(processRequested ? "uploaded" : "completed")
                .processResultJson(initialProcessResult(processRequested))
                .createdAt(now)
                .updatedAt(now)
                .deleted(false)
                .build();
        fileRecordRepository.insert(fileRecord);

        return FileUploadResponse.builder()
                .id(fileRecord.getId())
                .filename(fileRecord.getFilename())
                .contentType(fileRecord.getContentType())
                .size(fileRecord.getSize())
                .status("uploaded")
                .url(publicUrl(fileRecord))
                .build();
    }

    /**
     * 返回单个文件元数据。
     */
    public FileItemResponse getFileById(String userId, String fileId) {
        return toItemResponse(requireOwnedFile(userId, fileId));
    }

    /**
     * 返回当前用户的文件列表。
     */
    public List<FileItemResponse> getFiles(String userId) {
        return fileRecordRepository.findListByUserId(userId).stream()
                .map(fileRecord -> toItemResponse(fileRecord, false))
                .collect(Collectors.toList());
    }

    /**
     * 按文件名模糊搜索。
     * 兼容前端传入的星号通配符写法，并退化为 SQL LIKE 查询。
     */
    public List<FileItemResponse> searchFiles(String userId, String filename, Integer skip, Integer limit) {
        int actualSkip = skip == null || skip < 0 ? 0 : skip;
        int actualLimit = limit == null || limit <= 0 ? 50 : Math.min(limit, 200);
        String filenameLike = wildcardToLike(filename);

        return fileRecordRepository.searchByUserId(userId, filenameLike, actualSkip, actualLimit).stream()
                .map(fileRecord -> toItemResponse(fileRecord, false))
                .collect(Collectors.toList());
    }

    /**
     * 返回文件原始内容。
     * 该接口会兼容浏览器直接访问，因此不依赖 Authorization 头。
     */
    public ResponseEntity<Resource> getFileContent(String fileId) {
        FileRecord fileRecord = fileRecordRepository.findById(fileId);
        if (fileRecord == null) {
            throw new BusinessException("文件不存在");
        }

        Resource resource = fileStorageService.loadAsResource(fileRecord.getStoragePath());
        MediaType mediaType = MediaTypeFactory.getMediaType(fileRecord.getFilename())
                .orElseGet(() -> MediaType.parseMediaType(normalizeContentType(fileRecord.getContentType())));

        ContentDisposition disposition = ContentDisposition.inline()
                .filename(fileRecord.getFilename(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .cacheControl(CacheControl.noCache())
                .contentType(mediaType)
                .contentLength(resolveContentLength(fileRecord, resource))
                .body(resource);
    }

    /**
     * 返回普通 JSON 形式的文件处理状态。
     */
    public FileProcessStatusResponse getFileProcessStatus(String userId, String fileId) {
        FileRecord fileRecord = requireOwnedFile(userId, fileId);
        return currentStatus(fileRecord);
    }

    /**
     * 返回 SSE 形式的文件处理状态。
     * 第一阶段不做真实异步解析任务，而是在首次查询时即时补齐状态，保证前端流式监听逻辑能跑通。
     */
    public SseEmitter streamFileProcessStatus(String userId, String fileId) {
        FileRecord fileRecord = requireOwnedFile(userId, fileId);
        SseEmitter emitter = new SseEmitter(0L);

        Thread streamThread = new Thread(() -> {
            try {
                if ("uploaded".equals(fileRecord.getProcessStatus())) {
                    emitter.send(SseEmitter.event().data(FileProcessStatusResponse.builder()
                            .status("processing")
                            .progress(10)
                            .build()));
                    emitter.send(SseEmitter.event().data(FileProcessStatusResponse.builder()
                            .status("parsing")
                            .progress(60)
                            .build()));

                    FileRecord completed = completeProcessing(fileRecord);
                    emitter.send(SseEmitter.event().data(currentStatus(completed)));
                } else {
                    emitter.send(SseEmitter.event().data(currentStatus(fileRecord)));
                }

                emitter.send(SseEmitter.event().data("[DONE]"));
                emitter.complete();
            } catch (Exception exception) {
                log.error("推送文件处理状态失败: {}", fileId, exception);
                try {
                    emitter.send(SseEmitter.event().data(FileProcessStatusResponse.builder()
                            .status("failed")
                            .progress(100)
                            .error(exception.getMessage())
                            .build()));
                    emitter.send(SseEmitter.event().data("[DONE]"));
                } catch (IOException ignored) {
                    // 这里说明连接本身已经不可写，继续 completeWithError 即可。
                }
                emitter.completeWithError(exception);
            }
        });
        streamThread.setName("file-process-sse");
        streamThread.setDaemon(true);
        streamThread.start();

        return emitter;
    }

    /**
     * 更新文件文本内容。
     * 第一阶段先更新 extracted_text，供后续检索或预处理逻辑复用。
     */
    public FileOperationResponse updateFileContent(String userId, String fileId, String content) {
        requireOwnedFile(userId, fileId);
        fileRecordRepository.updateExtractedTextByIdAndUserId(fileId, userId, content, Instant.now().toEpochMilli());
        return FileOperationResponse.success();
    }

    /**
     * 逻辑删除当前用户的单个文件。
     */
    public FileOperationResponse deleteFileById(String userId, String fileId) {
        requireOwnedFile(userId, fileId);
        fileRecordRepository.softDeleteByIdAndUserId(fileId, userId, Instant.now().toEpochMilli());
        return FileOperationResponse.success();
    }

    /**
     * 逻辑删除当前用户的全部文件。
     */
    public FileOperationResponse deleteAllFiles(String userId) {
        fileRecordRepository.softDeleteAllByUserId(userId, Instant.now().toEpochMilli());
        return FileOperationResponse.success();
    }

    /**
     * 返回本地上传目录，兼容前端目录展示接口。
     */
    public Map<String, String> uploadDir() {
        Map<String, String> response = new LinkedHashMap<>();
        response.put("path", fileStorageService.uploadDir());
        return response;
    }

    private FileRecord requireOwnedFile(String userId, String fileId) {
        FileRecord fileRecord = fileRecordRepository.findByIdAndUserId(fileId, userId);
        if (fileRecord == null) {
            throw new BusinessException("文件不存在");
        }
        return fileRecord;
    }

    private Map<String, Object> parseMetadata(String metadata) {
        if (!StringUtils.hasText(metadata)) {
            return null;
        }

        try {
            Map<String, Object> metadataJson = objectMapper.readValue(metadata, new TypeReference<>() {
            });
            if (metadataJson == null) {
                return null;
            }
            return new LinkedHashMap<>(metadataJson);
        } catch (Exception exception) {
            throw new IllegalArgumentException("metadata必须是合法JSON对象");
        }
    }

    /**
     * 知识库页面会先走通用文件上传，再调用知识库挂接接口。
     * 这里提前拦截带 knowledge_id 的上传，避免无知识库权益用户绕过前端直接写入文件存储。
     */
    private void assertKnowledgeUploadAllowed(String userId, Map<String, Object> metadata) {
        if (!isKnowledgeUpload(metadata)) {
            return;
        }
        membershipService.assertUserCanAddKnowledgeFile(userId, stringValue(metadata.get("file_id")));
    }

    private boolean isKnowledgeUpload(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return false;
        }
        if (StringUtils.hasText(stringValue(metadata.get("knowledge_id")))
                || StringUtils.hasText(stringValue(metadata.get("knowledgeId")))) {
            return true;
        }
        String purpose = stringValue(metadata.get("purpose"));
        return "knowledge".equalsIgnoreCase(purpose)
                || "knowledge_upload".equalsIgnoreCase(purpose)
                || "knowledge_file".equalsIgnoreCase(purpose);
    }

    /**
     * 聊天附件走实时解析和模型上下文注入，文件过大会拖慢请求并增加内存压力。
     * 知识库上传保留 Spring multipart 的全局上限，后续可改为真正异步索引。
     */
    private void validateUploadSize(MultipartFile file, Map<String, Object> metadata) {
        if (isKnowledgeUpload(metadata)) {
            return;
        }
        if (file.getSize() > CHAT_UPLOAD_MAX_BYTES) {
            throw new BusinessException("聊天附件最大支持 " + readableBytes(CHAT_UPLOAD_MAX_BYTES));
        }
    }

    private String readableBytes(long bytes) {
        long mb = bytes / 1024L / 1024L;
        if (mb > 0 && mb * 1024L * 1024L == bytes) {
            return mb + "MB";
        }
        return bytes + " bytes";
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private Map<String, Object> initialProcessResult(boolean processRequested) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("process_requested", processRequested);
        return result;
    }

    private FileRecord completeProcessing(FileRecord fileRecord) {
        String extractedText = fileTextExtractionService.extractText(fileRecord);
        Map<String, Object> processResult = new LinkedHashMap<>();
        processResult.put("process_requested", true);
        processResult.put("filename", fileRecord.getFilename());
        processResult.put("content_type", fileRecord.getContentType());
        processResult.put("download_url", StringUtils.hasText(publicUrl(fileRecord))
                ? publicUrl(fileRecord)
                : "/api/v1/files/" + urlEncode(fileRecord.getId()) + "/content");
        if (StringUtils.hasText(extractedText)) {
            processResult.put("text_preview", extractedText.length() > 200 ? extractedText.substring(0, 200) : extractedText);
        }
        processResult.put("extracted_text_chars", extractedText == null ? 0 : extractedText.length());
        processResult.put("extracted_text_truncated", fileTextExtractionService.isTruncatedExtractedText(extractedText));
        processResult.put("max_extracted_text_chars", fileTextExtractionService.maxExtractedTextChars());

        fileRecord.setExtractedText(extractedText);
        fileRecord.setProcessStatus("completed");
        fileRecord.setProcessResultJson(processResult);
        fileRecord.setUpdatedAt(Instant.now().toEpochMilli());
        fileRecordRepository.updateProcessInfo(fileRecord);
        return fileRecordRepository.findByIdAndUserId(fileRecord.getId(), fileRecord.getUserId());
    }

    private FileProcessStatusResponse currentStatus(FileRecord fileRecord) {
        int progress = switch (String.valueOf(fileRecord.getProcessStatus())) {
            case "uploaded" -> 0;
            case "processing" -> 30;
            case "parsing" -> 60;
            case "failed" -> 100;
            default -> 100;
        };
        return FileProcessStatusResponse.builder()
                .status(fileRecord.getProcessStatus())
                .progress(progress)
                .data(fileRecord.getProcessResultJson())
                .build();
    }

    private FileItemResponse toItemResponse(FileRecord fileRecord) {
        return toItemResponse(fileRecord, true);
    }

    /**
     * 文件列表只返回元数据，不携带 extracted_text，避免列表接口批量泄露文件正文。
     * 单文件详情仍保留正文，供拥有者在需要时读取和编辑。
     */
    private FileItemResponse toItemResponse(FileRecord fileRecord, boolean includeDataContent) {
        return FileItemResponse.builder()
                .id(fileRecord.getId())
                .filename(fileRecord.getFilename())
                .contentType(fileRecord.getContentType())
                .size(fileRecord.getSize())
                .status(fileRecord.getProcessStatus())
                .url(publicUrl(fileRecord))
                .metadata(fileRecord.getMetadataJson())
                .dataContent(includeDataContent ? fileRecord.getExtractedText() : null)
                .createdAt(fileRecord.getCreatedAt())
                .updatedAt(fileRecord.getUpdatedAt())
                .build();
    }

    private String wildcardToLike(String filename) {
        if (!StringUtils.hasText(filename) || "*".equals(filename)) {
            return "%";
        }
        return filename.replace("*", "%");
    }

    private String resolveFilename(MultipartFile file) {
        if (StringUtils.hasText(file.getOriginalFilename())) {
            return file.getOriginalFilename();
        }
        return "upload.bin";
    }

    private String normalizeContentType(String contentType) {
        return StringUtils.hasText(contentType) ? contentType : MediaType.APPLICATION_OCTET_STREAM_VALUE;
    }

    private ObjectStorageService.UploadResult uploadToObjectStorage(MultipartFile file, String fileId) {
        if (!objectStorageService.isEnabled()) {
            return null;
        }
        try {
            return objectStorageService.upload(
                    file.getBytes(),
                    fileId,
                    resolveFilename(file),
                    normalizeContentType(file.getContentType())
            );
        } catch (IOException exception) {
            throw new BusinessException("读取上传文件失败，无法写入对象存储");
        }
    }

    private String publicUrl(FileRecord fileRecord) {
        if (fileRecord == null || fileRecord.getMetadataJson() == null) {
            return null;
        }
        Object publicUrl = fileRecord.getMetadataJson().get("public_url");
        return publicUrl == null ? null : String.valueOf(publicUrl).trim();
    }

    private String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private long resolveContentLength(FileRecord fileRecord, Resource resource) {
        if (fileRecord.getSize() != null) {
            return fileRecord.getSize();
        }
        try {
            return resource.contentLength();
        } catch (IOException exception) {
            return -1L;
        }
    }
}
