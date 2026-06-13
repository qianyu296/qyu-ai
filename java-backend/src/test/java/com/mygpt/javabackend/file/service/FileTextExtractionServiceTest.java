package com.mygpt.javabackend.file.service;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.junit.jupiter.api.Test;

class FileTextExtractionServiceTest {

    @Test
    void shouldPreserveDocxHeadingsAndTablesForStructuredChunking() throws Exception {
        byte[] bytes;
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
            XWPFParagraph title = document.createParagraph();
            title.setStyle("Heading1");
            title.createRun().setText("1 需求分析");

            XWPFParagraph body = document.createParagraph();
            body.createRun().setText("本节描述系统的核心业务要求。");

            XWPFTable table = document.createTable(2, 2);
            table.getRow(0).getCell(0).setText("角色");
            table.getRow(0).getCell(1).setText("用例");
            XWPFTableRow dataRow = table.getRow(1);
            dataRow.getCell(0).setText("管理员");
            dataRow.getCell(1).setText("新增记录");

            document.write(outputStream);
            bytes = outputStream.toByteArray();
        }

        FileTextExtractionService service = new FileTextExtractionService(null, null);

        String text = service.extractDocx(bytes);

        assertTrue(text.contains("# 1 需求分析"));
        assertTrue(text.contains("[TABLE_START]"));
        assertTrue(text.contains("| 角色 | 用例 |"));
        assertTrue(text.contains("| 管理员 | 新增记录 |"));
        assertTrue(text.contains("[TABLE_END]"));
    }
}
