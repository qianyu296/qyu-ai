package com.mygpt.javabackend.rag.dto;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示知识库文件列表项返回体。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class KnowledgeFileItemResponse {

    private String fileId;
    private String filename;
    private String knowledgeId;
    private String status;
    private String contentType;
    private Long size;
    private String processStatus;
    private Map<String, Object> processResult;
    private Long createdAt;
    private Long updatedAt;

    public Integer getChunkCount() {
        Object value = processResult == null ? null : processResult.get("chunk_count");
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? null : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    public String getEmbeddingError() {
        Object value = processResult == null ? null : processResult.get("embedding_error");
        return value == null ? null : String.valueOf(value);
    }

    public Long getIndexedAt() {
        Object value = processResult == null ? null : processResult.get("indexed_at");
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return value == null ? null : Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return null;
        }
    }
}
