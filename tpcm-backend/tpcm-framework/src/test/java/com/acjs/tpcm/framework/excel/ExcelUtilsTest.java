package com.acjs.tpcm.framework.excel;

import cn.idev.excel.annotation.ExcelProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ExcelUtils} 单元测试（覆盖写出至文件、同步读取与分批流式回调读取）
 */
class ExcelUtilsTest {

    public static class DemoRow {
        @ExcelProperty("账号")
        private String account;

        @ExcelProperty("姓名")
        private String name;

        public DemoRow() {
        }

        public DemoRow(String account, String name) {
            this.account = account;
            this.name = name;
        }

        public String getAccount() {
            return account;
        }

        public void setAccount(String account) {
            this.account = account;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @Test
    void shouldWriteSyncReadAndBatchStreamRead(@TempDir Path tempDir) throws Exception {
        List<DemoRow> rows = new ArrayList<>();
        for (int i = 1; i <= 7; i++) {
            rows.add(new DemoRow("user_" + i, "测试用户" + i));
        }

        Path xlsx = tempDir.resolve("users.xlsx");
        ExcelUtils.writeToFile(xlsx, "用户表", DemoRow.class, rows);
        assertTrue(Files.isRegularFile(xlsx));

        try (InputStream in = Files.newInputStream(xlsx)) {
            List<DemoRow> read = ExcelUtils.readSync(in, DemoRow.class);
            assertEquals(7, read.size());
            assertEquals("user_1", read.get(0).getAccount());
            assertEquals("测试用户7", read.get(6).getName());
        }

        // 分批流式读取（每批 3 条 -> 应触发 3 次回调：3 + 3 + 1）
        List<Integer> batchSizes = new ArrayList<>();
        try (InputStream in = Files.newInputStream(xlsx)) {
            long total = ExcelUtils.readBatch(in, DemoRow.class, 3, batch -> batchSizes.add(batch.size()));
            assertEquals(7L, total);
            assertEquals(List.of(3, 3, 1), batchSizes);
        }
    }

    @Test
    void shouldAppendTimestampByDefaultAndAllowDisablingOnHttpExport() {
        MockHttpServletResponse respWithTs = new MockHttpServletResponse();
        ExcelUtils.export(respWithTs, "系统操作审计日志", "操作审计", DemoRow.class, List.of(new DemoRow("a", "b")));
        String cdWithTs = URLDecoder.decode(respWithTs.getHeader("Content-Disposition"), StandardCharsets.UTF_8);
        assertTrue(cdWithTs.matches(".*系统操作审计日志_\\d{8}_\\d{6}\\.xlsx.*"), "实际响应头: " + cdWithTs);
        assertTrue(respWithTs.getContentAsByteArray().length > 0);

        MockHttpServletResponse respNoTs = new MockHttpServletResponse();
        ExcelUtils.export(respNoTs, "固定报表", "Sheet1", DemoRow.class, List.of(), false);
        String cdNoTs = URLDecoder.decode(respNoTs.getHeader("Content-Disposition"), StandardCharsets.UTF_8);
        assertTrue(cdNoTs.contains("固定报表.xlsx"));
        assertFalse(cdNoTs.matches(".*固定报表_\\d{8}_\\d{6}\\.xlsx.*"));
    }
}
