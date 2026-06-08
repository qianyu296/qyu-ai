package com.mygpt.javabackend.file.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import com.mygpt.javabackend.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

/**
 * 负责本地文件落盘和读取。
 * 第一阶段先使用项目目录下的本地存储，后续可平滑替换成 MinIO、OSS 等对象存储。
 */
@Slf4j
@Service
public class FileStorageService {

    private final Path uploadRoot;
    private final String uploadDirValue;

    public FileStorageService(@Value("${app.file.upload-dir:storage/uploads}") String uploadDir) {
        this.uploadDirValue = uploadDir;
        this.uploadRoot = Paths.get(uploadDir).toAbsolutePath().normalize();
    }

    /**
     * 保存上传文件，并返回最终落盘路径。
     * 这里按日期分目录，避免单目录下文件数过多影响后续排查和管理。
     */
    public String store(MultipartFile file, String fileId) {
        String originalFilename = StringUtils.hasText(file.getOriginalFilename()) ? file.getOriginalFilename() : "upload.bin";
        String safeFilename = sanitizeFilename(originalFilename);
        return storeBytes(readMultipartBytes(file, originalFilename), fileId, safeFilename);
    }

    /**
     * 保存已经在内存中的文件字节。
     * 生成图片归档会先从图像服务 URL 下载字节，再复用同一套本地存储目录结构。
     */
    public String storeBytes(byte[] bytes, String fileId, String filename) {
        String safeFilename = sanitizeFilename(StringUtils.hasText(filename) ? filename : "upload.bin");
        String dateFolder = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        Path targetDir = uploadRoot.resolve(dateFolder).normalize();
        Path targetFile = targetDir.resolve(fileId + "_" + safeFilename).normalize();

        ensureInUploadRoot(targetDir);
        ensureInUploadRoot(targetFile);

        try {
            Files.createDirectories(targetDir);
            Files.write(targetFile, bytes == null ? new byte[0] : bytes);
            return targetFile.toString();
        } catch (IOException exception) {
            log.error("保存文件失败: {}", filename, exception);
            throw new BusinessException("保存上传文件失败");
        }
    }

    private byte[] readMultipartBytes(MultipartFile file, String originalFilename) {
        try (InputStream inputStream = file.getInputStream()) {
            return inputStream.readAllBytes();
        } catch (IOException exception) {
            log.error("读取上传文件失败: {}", originalFilename, exception);
            throw new BusinessException("保存上传文件失败");
        }
    }

    /**
     * 读取已保存文件的资源对象，供下载接口直接输出二进制流。
     */
    public Resource loadAsResource(String storagePath) {
        Path filePath = Paths.get(storagePath).toAbsolutePath().normalize();
        ensureInUploadRoot(filePath);
        Resource resource = new FileSystemResource(filePath);
        if (!resource.exists() || !resource.isReadable()) {
            throw new BusinessException("文件不存在或无法读取");
        }
        return resource;
    }

    /**
     * 返回当前上传目录给前端展示。
     */
    public String uploadDir() {
        return uploadDirValue;
    }

    private void ensureInUploadRoot(Path path) {
        Path normalizedRoot = uploadRoot.toAbsolutePath().normalize();
        Path normalizedPath = path.toAbsolutePath().normalize();
        if (!normalizedPath.startsWith(normalizedRoot)) {
            throw new IllegalStateException("文件路径越界: " + normalizedPath);
        }
    }

    private String sanitizeFilename(String filename) {
        String cleaned = Paths.get(filename).getFileName().toString();
        cleaned = cleaned.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (!StringUtils.hasText(cleaned)) {
            cleaned = "file_" + UUID.randomUUID().toString().replace("-", "");
        }
        return cleaned;
    }
}
