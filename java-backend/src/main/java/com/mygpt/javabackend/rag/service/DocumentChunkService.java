package com.mygpt.javabackend.rag.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.file.repository.FileRecordRepository;
import com.mygpt.javabackend.file.service.FileStorageService;
import com.mygpt.javabackend.rag.dto.RagRuntimeConfig;
import com.mygpt.javabackend.rag.entity.RagDocumentChunk;
import com.mygpt.javabackend.rag.repository.RagDocumentChunkRepository;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * 负责知识库文件文本抽取、MySQL 分块落库，以及调用 Python RAG 运行时完成索引写入/删除。
 */
@Service
public class DocumentChunkService {

    private final RagDocumentChunkRepository ragDocumentChunkRepository;
    private final FileRecordRepository fileRecordRepository;
    private final FileStorageService fileStorageService;
    private final RetrievalConfigService retrievalConfigService;
    private final PythonAiGatewayRagClient pythonAiGatewayRagClient;

    public DocumentChunkService(
            RagDocumentChunkRepository ragDocumentChunkRepository,
            FileRecordRepository fileRecordRepository,
            FileStorageService fileStorageService,
            RetrievalConfigService retrievalConfigService,
            PythonAiGatewayRagClient pythonAiGatewayRagClient
    ) {
        this.ragDocumentChunkRepository = ragDocumentChunkRepository;
        this.fileRecordRepository = fileRecordRepository;
        this.fileStorageService = fileStorageService;
        this.retrievalConfigService = retrievalConfigService;
        this.pythonAiGatewayRagClient = pythonAiGatewayRagClient;
    }

    public int indexFile(String knowledgeId, FileRecord fileRecord) {
        deleteFileChunksSilently(knowledgeId, fileRecord);

        String extractedText = ensureExtractedText(fileRecord);
        fileRecord.setExtractedText(extractedText);
        try {
            RagRuntimeConfig runtimeConfig = retrievalConfigService.getRuntimeConfig();
            PythonAiGatewayRagClient.RagIndexFileResult result = pythonAiGatewayRagClient.indexFile(
                    fileRecord.getUserId(),
                    knowledgeId,
                    fileRecord,
                    extractedText,
                    runtimeConfig
            );
            List<RagDocumentChunk> chunks = toChunks(knowledgeId, fileRecord, result.chunks());
            if (chunks.isEmpty()) {
                updateFileRecordStatus(fileRecord, "parsed", 0, null);
                return 0;
            }
            ragDocumentChunkRepository.batchInsert(chunks);
            updateFileRecordStatus(fileRecord, "indexed", chunks.size(), null);
            return chunks.size();
        } catch (Exception exception) {
            updateFileRecordStatus(fileRecord, "embedding_failed", 0, exception.getMessage());
            return 0;
        }
    }

    public int reindexKnowledge(String knowledgeId, List<FileRecord> fileRecords) {
        resetKnowledge(knowledgeId, fileRecords);
        int totalChunks = 0;
        for (FileRecord fileRecord : fileRecords) {
            totalChunks += indexFile(knowledgeId, fileRecord);
        }
        return totalChunks;
    }

    public void resetKnowledge(String knowledgeId, List<FileRecord> fileRecords) {
        for (FileRecord fileRecord : fileRecords) {
            deleteFileChunksSilently(knowledgeId, fileRecord);
        }
        ragDocumentChunkRepository.deleteByKnowledgeId(knowledgeId);
        for (FileRecord fileRecord : fileRecords) {
            updateFileRecordStatus(fileRecord, "parsed", 0, null);
        }
    }

    public void deleteFileChunks(String knowledgeId, FileRecord fileRecord) {
        pythonAiGatewayRagClient.deleteFile(
                fileRecord.getUserId(),
                knowledgeId,
                fileRecord.getId(),
                retrievalConfigService.getRuntimeConfig()
        );
        ragDocumentChunkRepository.deleteByKnowledgeIdAndFileId(knowledgeId, fileRecord.getId());
        updateFileRecordStatus(fileRecord, "parsed", 0, null);
    }

    public List<RagDocumentChunk> previewKnowledgeChunks(String knowledgeId, int page, int pageSize) {
        if (!StringUtils.hasText(knowledgeId)) {
            return List.of();
        }
        int safePage = Math.max(1, page);
        int safePageSize = Math.max(1, Math.min(pageSize, 100));
        int offset = (safePage - 1) * safePageSize;
        return ragDocumentChunkRepository.findPreviewByKnowledgeId(knowledgeId, offset, safePageSize);
    }

    private List<RagDocumentChunk> toChunks(
            String knowledgeId,
            FileRecord fileRecord,
            List<PythonAiGatewayRagClient.RagChunkPayload> chunkPayloads
    ) {
        if (chunkPayloads == null || chunkPayloads.isEmpty()) {
            return List.of();
        }
        List<RagDocumentChunk> chunks = new ArrayList<>();
        long now = Instant.now().toEpochMilli();
        for (PythonAiGatewayRagClient.RagChunkPayload payload : chunkPayloads) {
            String content = payload.content() == null ? null : payload.content().trim();
            if (!StringUtils.hasText(content)) {
                continue;
            }
            chunks.add(RagDocumentChunk.builder()
                    .id(StringUtils.hasText(payload.chunkId())
                            ? payload.chunkId()
                            : "chunk_" + UUID.randomUUID().toString().replace("-", ""))
                    .knowledgeId(knowledgeId)
                    .fileId(fileRecord.getId())
                    .chunkNo(payload.chunkNo() == null ? 0 : payload.chunkNo())
                    .contentText(content)
                    .embeddingRef(payload.embeddingRef())
                    .metaJson(payload.metadata() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(payload.metadata()))
                    .createdAt(now)
                    .build());
        }
        return chunks;
    }

    private void deleteFileChunksSilently(String knowledgeId, FileRecord fileRecord) {
        try {
            deleteFileChunks(knowledgeId, fileRecord);
        } catch (Exception ignored) {
            ragDocumentChunkRepository.deleteByKnowledgeIdAndFileId(knowledgeId, fileRecord.getId());
        }
    }

    private void updateFileRecordStatus(FileRecord fileRecord, String processStatus, int chunkCount, String errorMessage) {
        Map<String, Object> result = fileRecord.getProcessResultJson() == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(fileRecord.getProcessResultJson());
        result.put("chunk_count", chunkCount);
        result.put("indexed_at", Instant.now().toEpochMilli());
        if (StringUtils.hasText(errorMessage)) {
            result.put("embedding_error", errorMessage);
        } else {
            result.remove("embedding_error");
        }

        fileRecord.setProcessStatus(processStatus);
        fileRecord.setProcessResultJson(result);
        fileRecord.setUpdatedAt(Instant.now().toEpochMilli());
        fileRecordRepository.updateProcessInfo(fileRecord);
    }

    private String ensureExtractedText(FileRecord fileRecord) {
        if (StringUtils.hasText(fileRecord.getExtractedText())) {
            return fileRecord.getExtractedText();
        }
        try {
            Resource resource = fileStorageService.loadAsResource(fileRecord.getStoragePath());
            byte[] bytes = resource.getInputStream().readAllBytes();
            if (isDocxFile(fileRecord)) {
                return extractDocxText(bytes);
            }
            if (!isTextLikeFile(fileRecord)) {
                return null;
            }
            return decodeTextBytes(bytes);
        } catch (IOException exception) {
            return null;
        }
    }

    private String extractDocxText(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }

        Set<String> targetEntries = new LinkedHashSet<>();
        targetEntries.add("word/document.xml");

        StringBuilder builder = new StringBuilder();
        try (ZipInputStream zipInputStream = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zipInputStream.getNextEntry()) != null) {
                String name = entry.getName();
                if (!targetEntries.contains(name) && !name.startsWith("word/header") && !name.startsWith("word/footer")) {
                    continue;
                }

                byte[] xmlBytes = zipInputStream.readAllBytes();
                String text = extractWordXmlText(xmlBytes);
                if (!StringUtils.hasText(text)) {
                    continue;
                }

                if (builder.length() > 0) {
                    builder.append("\n\n");
                }
                builder.append(text.trim());
            }
        } catch (Exception exception) {
            return null;
        }

        String result = normalizeExtractedText(builder.toString());
        return StringUtils.hasText(result) ? result : null;
    }

    private String extractWordXmlText(byte[] xmlBytes) {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            var builder = factory.newDocumentBuilder();
            var document = builder.parse(new ByteArrayInputStream(xmlBytes));
            StringBuilder textBuilder = new StringBuilder();
            appendWordNodeText(document.getDocumentElement(), textBuilder);
            return normalizeExtractedText(textBuilder.toString());
        } catch (Exception exception) {
            return null;
        }
    }

    private void appendWordNodeText(Node node, StringBuilder builder) {
        if (node == null) {
            return;
        }

        String localName = node.getLocalName();
        if ("t".equals(localName)) {
            builder.append(node.getTextContent());
            return;
        }
        if ("tab".equals(localName)) {
            builder.append('\t');
            return;
        }
        if ("br".equals(localName) || "cr".equals(localName)) {
            builder.append('\n');
            return;
        }

        NodeList children = node.getChildNodes();
        for (int index = 0; index < children.getLength(); index++) {
            appendWordNodeText(children.item(index), builder);
        }

        if ("p".equals(localName) || "tr".equals(localName) || "tbl".equals(localName)) {
            builder.append('\n');
        }
    }

    private String decodeTextBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }

        BomAwareDecodedText bomText = decodeWithBom(bytes);
        if (bomText != null) {
            return normalizeExtractedText(bomText.text());
        }

        List<Charset> candidates = new ArrayList<>();
        candidates.add(StandardCharsets.UTF_8);
        candidates.add(StandardCharsets.UTF_16LE);
        candidates.add(StandardCharsets.UTF_16BE);
        candidates.add(Charset.forName("GB18030"));
        candidates.add(Charset.forName("GBK"));

        for (Charset charset : candidates) {
            String decoded = tryDecodeStrict(bytes, charset);
            if (decoded != null) {
                return normalizeExtractedText(decoded);
            }
        }

        return normalizeExtractedText(new String(bytes, StandardCharsets.UTF_8));
    }

    private BomAwareDecodedText decodeWithBom(byte[] bytes) {
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF) {
            return new BomAwareDecodedText(new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8));
        }
        if (bytes.length >= 2
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xFE) {
            return new BomAwareDecodedText(new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE));
        }
        if (bytes.length >= 2
                && (bytes[0] & 0xFF) == 0xFE
                && (bytes[1] & 0xFF) == 0xFF) {
            return new BomAwareDecodedText(new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE));
        }
        return null;
    }

    private String tryDecodeStrict(byte[] bytes, Charset charset) {
        try {
            CharsetDecoder decoder = charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return decoder.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException exception) {
            return null;
        }
    }

    private String normalizeExtractedText(String text) {
        if (!StringUtils.hasText(text)) {
            return text;
        }
        String normalized = text
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .replace('\u00A0', ' ');
        normalized = HtmlUtils.htmlUnescape(normalized);
        normalized = normalized.replaceAll("[\\t\\x0B\\f]+", " ");
        normalized = normalized.replaceAll("\\n{3,}", "\n\n");
        return normalized.trim();
    }

    private boolean isDocxFile(FileRecord fileRecord) {
        String contentType = StringUtils.hasText(fileRecord.getContentType())
                ? fileRecord.getContentType()
                : MediaType.APPLICATION_OCTET_STREAM_VALUE;
        String filename = fileRecord.getFilename() == null ? "" : fileRecord.getFilename().toLowerCase();

        return filename.endsWith(".docx")
                || contentType.contains("officedocument.wordprocessingml.document");
    }

    private boolean isTextLikeFile(FileRecord fileRecord) {
        String contentType = StringUtils.hasText(fileRecord.getContentType())
                ? fileRecord.getContentType()
                : MediaType.APPLICATION_OCTET_STREAM_VALUE;
        String filename = fileRecord.getFilename() == null ? "" : fileRecord.getFilename().toLowerCase();

        return contentType.startsWith("text/")
                || contentType.contains("json")
                || contentType.contains("xml")
                || filename.endsWith(".md")
                || filename.endsWith(".txt")
                || filename.endsWith(".json")
                || filename.endsWith(".xml")
                || filename.endsWith(".csv")
                || filename.endsWith(".yaml")
                || filename.endsWith(".yml");
    }

    private record BomAwareDecodedText(String text) {
    }
}
