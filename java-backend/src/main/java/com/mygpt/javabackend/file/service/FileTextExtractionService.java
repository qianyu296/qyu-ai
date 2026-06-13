package com.mygpt.javabackend.file.service;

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
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mygpt.javabackend.file.entity.FileRecord;
import com.mygpt.javabackend.file.repository.FileRecordRepository;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.hwpf.usermodel.Paragraph;
import org.apache.poi.hwpf.usermodel.Range;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.tika.exception.TikaException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.xml.sax.SAXException;

/**
 * 统一负责上传文件的文本抽取。
 * 聊天附件、知识库索引和文件处理状态都复用这里，避免不同入口对同一格式的解析结果不一致。
 */
@Slf4j
@Service
public class FileTextExtractionService {

    private static final int MAX_EXCEL_ROWS_PER_SHEET = 5000;
    private static final int MAX_TIKA_CHARS = 2_000_000;
    private static final int MAX_EXTRACTED_TEXT_CHARS = 200_000;
    private static final Pattern DOCX_HEADING_STYLE_PATTERN = Pattern.compile(
            "(?i).*?(?:heading\\s*([1-6])|heading([1-6])|标题\\s*([1-6])|标题([1-6])).*"
    );
    private static final Pattern NUMBERED_HEADING_PATTERN = Pattern.compile("^\\s*([0-9]+(?:\\.[0-9]+){0,5})\\s+\\S.{1,120}$");
    private static final Pattern CHINESE_HEADING_PATTERN = Pattern.compile("^\\s*第[一二三四五六七八九十0-9]+[章节部分]\\s*\\S?.{0,120}$");
    private static final String TRUNCATED_NOTICE = "\n\n[文件内容过长，已截断，只保留前 "
            + MAX_EXTRACTED_TEXT_CHARS
            + " 字符]";

    private final FileStorageService fileStorageService;
    private final FileRecordRepository fileRecordRepository;

    public FileTextExtractionService(
            FileStorageService fileStorageService,
            FileRecordRepository fileRecordRepository
    ) {
        this.fileStorageService = fileStorageService;
        this.fileRecordRepository = fileRecordRepository;
    }

    /**
     * 确保文件已有 extracted_text。
     * 若数据库中没有文本，会从原文件解析并回写，后续聊天和知识库索引可直接复用。
     */
    public String ensureExtractedText(FileRecord fileRecord) {
        if (fileRecord == null) {
            return null;
        }
        if (StringUtils.hasText(fileRecord.getExtractedText())) {
            String limitedText = limitExtractedText(normalizeExtractedText(fileRecord.getExtractedText()));
            if (!limitedText.equals(fileRecord.getExtractedText())) {
                fileRecord.setExtractedText(limitedText);
                fileRecordRepository.updateExtractedTextByIdAndUserId(
                        fileRecord.getId(),
                        fileRecord.getUserId(),
                        limitedText,
                        Instant.now().toEpochMilli()
                );
            }
            return limitedText;
        }

        String extractedText = extractText(fileRecord);
        if (!StringUtils.hasText(extractedText)) {
            return null;
        }

        fileRecord.setExtractedText(extractedText);
        fileRecordRepository.updateExtractedTextByIdAndUserId(
                fileRecord.getId(),
                fileRecord.getUserId(),
                extractedText,
                Instant.now().toEpochMilli()
        );
        return extractedText;
    }

    /**
     * 根据文件类型抽取可交给模型阅读的纯文本。
     * 对 Office/PDF 使用专用库保证结构稳定；其它文档格式交给 Tika 兜底。
     */
    public String extractText(FileRecord fileRecord) {
        if (fileRecord == null || !StringUtils.hasText(fileRecord.getStoragePath())) {
            return null;
        }
        if (!isExtractable(fileRecord)) {
            return null;
        }

        try {
            Resource resource = fileStorageService.loadAsResource(fileRecord.getStoragePath());
            byte[] bytes = resource.getInputStream().readAllBytes();
            if (bytes.length == 0) {
                return null;
            }

            String filename = normalizedFilename(fileRecord);
            String contentType = normalizedContentType(fileRecord);
            String text;
            if (isPdf(filename, contentType)) {
                text = extractPdf(bytes);
            } else if (isExcel(filename, contentType)) {
                text = extractExcel(bytes);
            } else if (isDocx(filename, contentType)) {
                text = extractDocx(bytes);
            } else if (isDoc(filename, contentType)) {
                text = extractDoc(bytes);
            } else if (isTextLike(filename, contentType)) {
                text = decodeTextBytes(bytes);
            } else {
                text = extractWithTika(bytes, filename, contentType);
            }
            return limitExtractedText(normalizeExtractedText(text));
        } catch (Exception | LinkageError exception) {
            log.warn("文件文本抽取失败: fileId={}, filename={}, errorType={}, message={}",
                    fileRecord.getId(),
                    fileRecord.getFilename(),
                    exception.getClass().getSimpleName(),
                    exception.getMessage());
            return null;
        }
    }

    public boolean isExtractable(FileRecord fileRecord) {
        String filename = normalizedFilename(fileRecord);
        String contentType = normalizedContentType(fileRecord);
        return isTextLike(filename, contentType)
                || isPdf(filename, contentType)
                || isExcel(filename, contentType)
                || isDocx(filename, contentType)
                || isDoc(filename, contentType)
                || contentType.contains("rtf")
                || contentType.contains("opendocument")
                || contentType.contains("officedocument");
    }

    /**
     * 返回统一抽取文本上限，处理状态和前端提示可以基于该值说明截断策略。
     */
    public int maxExtractedTextChars() {
        return MAX_EXTRACTED_TEXT_CHARS;
    }

    /**
     * 判断文本是否包含统一截断标记，避免调用方用长度猜测截断状态。
     */
    public boolean isTruncatedExtractedText(String text) {
        return text != null && text.endsWith(TRUNCATED_NOTICE);
    }

    private String extractPdf(byte[] bytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            StringBuilder builder = new StringBuilder();
            PDFTextStripper stripper = new PDFTextStripper();
            int pageCount = document.getNumberOfPages();
            for (int page = 1; page <= pageCount; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageText = stripper.getText(document);
                if (!StringUtils.hasText(pageText)) {
                    continue;
                }
                appendSectionHeader(builder, "Page " + page);
                builder.append(pageText.strip()).append('\n');
            }
            return builder.toString();
        }
    }

    private String extractExcel(byte[] bytes) throws IOException {
        StringBuilder builder = new StringBuilder();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            DataFormatter formatter = new DataFormatter();
            for (int sheetIndex = 0; sheetIndex < workbook.getNumberOfSheets(); sheetIndex++) {
                Sheet sheet = workbook.getSheetAt(sheetIndex);
                appendSectionHeader(builder, "Sheet: " + sheet.getSheetName());
                int rowCount = 0;
                for (Row row : sheet) {
                    if (rowCount >= MAX_EXCEL_ROWS_PER_SHEET) {
                        builder.append("[已截断：单个 Sheet 超过 ")
                                .append(MAX_EXCEL_ROWS_PER_SHEET)
                                .append(" 行]\n");
                        break;
                    }
                    List<String> values = new ArrayList<>();
                    short lastCell = row.getLastCellNum();
                    for (int cellIndex = 0; cellIndex < Math.max(lastCell, 0); cellIndex++) {
                        Cell cell = row.getCell(cellIndex, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
                        values.add(cell == null ? "" : formatter.formatCellValue(cell, evaluator).trim());
                    }
                    String line = String.join("\t", values).stripTrailing();
                    if (StringUtils.hasText(line)) {
                        builder.append(line).append('\n');
                    }
                    rowCount++;
                }
                builder.append('\n');
            }
        }
        return builder.toString();
    }

    String extractDocx(byte[] bytes) throws IOException {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder builder = new StringBuilder();
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    appendDocxParagraph(builder, paragraph);
                } else if (element instanceof XWPFTable table) {
                    appendDocxTable(builder, table);
                }
            }
            return builder.toString();
        }
    }

    /**
     * DOCX 入库需要保留章节边界。这里把 Word 标题样式和常见编号标题统一转成 Markdown 标题，
     * 下游分块器即可用通用结构信号生成 heading_path、section_title 和父子块元数据。
     */
    private void appendDocxParagraph(StringBuilder builder, XWPFParagraph paragraph) {
        String text = paragraph.getText();
        if (!StringUtils.hasText(text)) {
            return;
        }
        String normalized = normalizeInlineText(text);
        if (!StringUtils.hasText(normalized)) {
            return;
        }
        int headingLevel = resolveDocxHeadingLevel(paragraph, normalized);
        if (headingLevel > 0) {
            appendBlankLineIfNeeded(builder);
            builder.append("#".repeat(Math.min(headingLevel, 6)))
                    .append(' ')
                    .append(normalized)
                    .append('\n');
            return;
        }
        builder.append(normalized).append('\n');
    }

    /**
     * 表格直接拉平成普通文本会丢失行列关系。Markdown 表格既便于模型阅读，也方便 Python 分块器识别 table 块。
     */
    private void appendDocxTable(StringBuilder builder, XWPFTable table) {
        List<List<String>> rows = new ArrayList<>();
        int columnCount = 0;
        for (XWPFTableRow row : table.getRows()) {
            List<String> values = new ArrayList<>();
            for (XWPFTableCell cell : row.getTableCells()) {
                values.add(escapeMarkdownTableCell(normalizeInlineText(cell.getText())));
            }
            if (values.stream().anyMatch(StringUtils::hasText)) {
                columnCount = Math.max(columnCount, values.size());
                rows.add(values);
            }
        }
        if (rows.isEmpty()) {
            return;
        }
        appendBlankLineIfNeeded(builder);
        builder.append("[TABLE_START]\n");
        appendMarkdownTableRow(builder, rows.get(0), columnCount);
        appendMarkdownTableSeparator(builder, columnCount);
        for (int index = 1; index < rows.size(); index++) {
            appendMarkdownTableRow(builder, rows.get(index), columnCount);
        }
        builder.append("[TABLE_END]\n\n");
    }

    private int resolveDocxHeadingLevel(XWPFParagraph paragraph, String text) {
        String style = paragraph.getStyle();
        if (StringUtils.hasText(style)) {
            Matcher matcher = DOCX_HEADING_STYLE_PATTERN.matcher(style);
            if (matcher.matches()) {
                for (int index = 1; index <= matcher.groupCount(); index++) {
                    if (StringUtils.hasText(matcher.group(index))) {
                        return Integer.parseInt(matcher.group(index));
                    }
                }
            }
        }
        if (CHINESE_HEADING_PATTERN.matcher(text).matches()) {
            return 1;
        }
        Matcher numberedMatcher = NUMBERED_HEADING_PATTERN.matcher(text);
        if (numberedMatcher.matches()) {
            String number = numberedMatcher.group(1);
            return Math.min(6, (int) number.chars().filter(value -> value == '.').count() + 1);
        }
        return 0;
    }

    private void appendMarkdownTableRow(StringBuilder builder, List<String> values, int columnCount) {
        builder.append('|');
        for (int index = 0; index < columnCount; index++) {
            String value = index < values.size() ? values.get(index) : "";
            builder.append(' ').append(value).append(" |");
        }
        builder.append('\n');
    }

    private void appendMarkdownTableSeparator(StringBuilder builder, int columnCount) {
        builder.append('|');
        for (int index = 0; index < columnCount; index++) {
            builder.append(" --- |");
        }
        builder.append('\n');
    }

    private String escapeMarkdownTableCell(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        return value.replace("|", "\\|");
    }

    private String normalizeInlineText(String text) {
        if (!StringUtils.hasText(text)) {
            return "";
        }
        return text
                .replace('\r', '\n')
                .replace('\u00A0', ' ')
                .replaceAll("\\s*\\n\\s*", "<br>")
                .replaceAll("[\\t\\x0B\\f ]{2,}", " ")
                .trim();
    }

    private void appendBlankLineIfNeeded(StringBuilder builder) {
        if (builder.length() == 0) {
            return;
        }
        String value = builder.toString();
        if (!value.endsWith("\n\n")) {
            if (!value.endsWith("\n")) {
                builder.append('\n');
            }
            builder.append('\n');
        }
    }

    private String extractDoc(byte[] bytes) throws IOException {
        try (HWPFDocument document = new HWPFDocument(new ByteArrayInputStream(bytes));
             WordExtractor extractor = new WordExtractor(document)) {
            String plainText = extractDocPlainParagraphs(document);
            if (StringUtils.hasText(plainText)) {
                return plainText;
            }
            return extractor.getText();
        }
    }

    /**
     * 老版 .doc 文件中的列表表结构可能不完整，POI 的 WordExtractor 会尝试转换列表并打印 NPE 栈。
     * 聊天附件只需要纯文本时，直接读取段落内容更稳，也能避开损坏列表元数据带来的噪声。
     */
    private String extractDocPlainParagraphs(HWPFDocument document) {
        StringBuilder builder = new StringBuilder();
        Range range = document.getRange();
        int paragraphCount = range.numParagraphs();
        for (int index = 0; index < paragraphCount; index++) {
            Paragraph paragraph = range.getParagraph(index);
            if (paragraph == null) {
                continue;
            }
            String text = paragraph.text();
            if (!StringUtils.hasText(text)) {
                continue;
            }
            builder.append(text.replace('\r', '\n'));
            if (!builder.toString().endsWith("\n")) {
                builder.append('\n');
            }
        }
        return builder.toString();
    }

    private String extractWithTika(byte[] bytes, String filename, String contentType)
            throws IOException, TikaException, SAXException {
        Metadata metadata = new Metadata();
        if (StringUtils.hasText(filename)) {
            metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, filename);
        }
        if (StringUtils.hasText(contentType)) {
            metadata.set(Metadata.CONTENT_TYPE, contentType);
        }
        BodyContentHandler handler = new BodyContentHandler(MAX_TIKA_CHARS);
        AutoDetectParser parser = new AutoDetectParser();
        parser.parse(new ByteArrayInputStream(bytes), handler, metadata, new ParseContext());
        return handler.toString();
    }

    private void appendSectionHeader(StringBuilder builder, String title) {
        if (builder.length() > 0) {
            builder.append('\n');
        }
        builder.append("## ").append(title).append('\n');
    }

    private String decodeTextBytes(byte[] bytes) {
        BomAwareDecodedText bomText = decodeWithBom(bytes);
        if (bomText != null) {
            return bomText.text();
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
                return decoded;
            }
        }

        return new String(bytes, StandardCharsets.UTF_8);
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
            return null;
        }
        String normalized = text
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .replace('\u00A0', ' ');
        normalized = normalized.replaceAll("[\\t\\x0B\\f]+", " ");
        normalized = normalized.replaceAll("[ ]{2,}", " ");
        normalized = normalized.replaceAll("\\n[ \\t]+", "\n");
        normalized = normalized.replaceAll("\\n{3,}", "\n\n");
        return normalized.trim();
    }

    /**
     * 对入库文本做硬截断，避免超大文档把数据库和后续模型上下文拖垮。
     */
    private String limitExtractedText(String text) {
        if (!StringUtils.hasText(text) || text.length() <= MAX_EXTRACTED_TEXT_CHARS) {
            return text;
        }
        int keepChars = Math.max(0, MAX_EXTRACTED_TEXT_CHARS - TRUNCATED_NOTICE.length());
        return text.substring(0, keepChars).stripTrailing() + TRUNCATED_NOTICE;
    }

    private boolean isTextLike(String filename, String contentType) {
        return contentType.startsWith("text/")
                || contentType.contains("json")
                || contentType.contains("xml")
                || filename.endsWith(".md")
                || filename.endsWith(".markdown")
                || filename.endsWith(".txt")
                || filename.endsWith(".json")
                || filename.endsWith(".xml")
                || filename.endsWith(".csv")
                || filename.endsWith(".tsv")
                || filename.endsWith(".yaml")
                || filename.endsWith(".yml")
                || filename.endsWith(".log");
    }

    private boolean isPdf(String filename, String contentType) {
        return filename.endsWith(".pdf") || contentType.contains("pdf");
    }

    private boolean isExcel(String filename, String contentType) {
        return filename.endsWith(".xlsx")
                || filename.endsWith(".xls")
                || contentType.contains("spreadsheet")
                || contentType.contains("excel");
    }

    private boolean isDocx(String filename, String contentType) {
        return filename.endsWith(".docx")
                || contentType.contains("officedocument.wordprocessingml.document");
    }

    private boolean isDoc(String filename, String contentType) {
        return filename.endsWith(".doc")
                || "application/msword".equals(contentType);
    }

    private String normalizedFilename(FileRecord fileRecord) {
        return fileRecord.getFilename() == null ? "" : fileRecord.getFilename().toLowerCase();
    }

    private String normalizedContentType(FileRecord fileRecord) {
        return StringUtils.hasText(fileRecord.getContentType())
                ? fileRecord.getContentType().toLowerCase()
                : MediaType.APPLICATION_OCTET_STREAM_VALUE;
    }

    private record BomAwareDecodedText(String text) {
    }
}
