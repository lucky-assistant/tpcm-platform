package com.acjs.tpcm.framework.excel;

import cn.idev.excel.ExcelWriter;
import cn.idev.excel.FastExcel;
import cn.idev.excel.context.AnalysisContext;
import cn.idev.excel.read.listener.ReadListener;
import cn.idev.excel.write.metadata.WriteSheet;
import cn.idev.excel.write.style.column.LongestMatchColumnWidthStyleStrategy;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.FileUtils;
import com.acjs.tpcm.framework.file.WebFileDownloadUtils;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 轻量级流式 Excel 导入导出工具类（基于 {@code FastExcel}，置于 framework 模块避免 POI 膨胀污染 common）
 * <p>
 * 核心能力：
 * 1. Web 流式导出 {@link #export}：自适应列宽 + RFC 5987 中文零乱码响应头，导出 10 万行内存恒定在数十 MB 以内；
 * 2. 非 Web 导出 {@link #writeToStream} / {@link #writeToFile}：适用于异步报表生成、定时任务落盘与单测；
 * 3. 中小文件同步读 {@link #readSync} 与大文件分批流式读 {@link #readBatch}（每批回调消费并清空缓冲，彻底杜绝大表导入 OOM）。
 * </p>
 */
public final class ExcelUtils {

    private static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final int DEFAULT_BATCH_SIZE = 500;
    private static final DateTimeFormatter EXPORT_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private ExcelUtils() {
    }

    /**
     * 将数据列表流式导出为带时间戳后缀（{@code _yyyyMMdd_HHmmss.xlsx}）的 Excel 响应
     *
     * @param response  HttpServletResponse
     * @param fileTitle 不含后缀的报表标题（如 "系统操作审计日志"）
     * @param sheetName 工作表名称
     * @param headClass 标注了 @ExcelProperty 的导出模型类
     * @param dataList  待导出数据列表
     */
    public static <T> void export(
            HttpServletResponse response,
            String fileTitle,
            String sheetName,
            Class<T> headClass,
            List<T> dataList) {
        export(response, fileTitle, sheetName, headClass, dataList, true);
    }

    /**
     * 将数据列表流式导出为 .xlsx 文件响应，支持按需控制是否追加时间戳后缀
     *
     * @param response        HttpServletResponse
     * @param fileTitle       不含后缀的报表标题（为空时回退为 export_data）
     * @param sheetName       工作表名称
     * @param headClass       标注了 @ExcelProperty 的导出模型类
     * @param dataList        待导出数据列表
     * @param appendTimestamp 是否自动追加 {@code _yyyyMMdd_HHmmss} 时间戳后缀
     */
    public static <T> void export(
            HttpServletResponse response,
            String fileTitle,
            String sheetName,
            Class<T> headClass,
            List<T> dataList,
            boolean appendTimestamp) {
        String baseTitle = (fileTitle == null || fileTitle.isBlank()) ? "export_data" : fileTitle.trim();
        String filename = (appendTimestamp
                ? baseTitle + "_" + LocalDateTime.now().format(EXPORT_TIME_FORMATTER)
                : baseTitle) + ".xlsx";
        WebFileDownloadUtils.applyAttachmentHeaders(response, filename, XLSX_CONTENT_TYPE);
        try {
            writeToStream(response.getOutputStream(), sheetName, headClass, dataList);
        } catch (IOException e) {
            resetResponseIfUncommitted(response);
            throw new BizException("导出 Excel 文件流失败: " + e.getMessage());
        } catch (RuntimeException e) {
            resetResponseIfUncommitted(response);
            throw e;
        }
    }

    private static void resetResponseIfUncommitted(HttpServletResponse response) {
        if (response != null && !response.isCommitted()) {
            // 清除已设置的附件下载头，防止 GlobalExceptionHandler 返回的 JSON 报错被浏览器当成损坏 .xlsx 下载
            response.reset();
        }
    }

    /**
     * 按批游标流式导出为 .xlsx 文件响应（适合万级导出，避免一次性将全部记录拉入 JVM 内存）。
     * {@code batchSupplier} 每次返回一批数据，返回 {@code null} 或空集合时结束写入。
     */
    public static <T> void exportByBatch(
            HttpServletResponse response,
            String fileTitle,
            String sheetName,
            Class<T> headClass,
            Supplier<List<T>> batchSupplier) {
        Objects.requireNonNull(batchSupplier, "分批数据提供器不能为空");
        String baseTitle = (fileTitle == null || fileTitle.isBlank()) ? "export_data" : fileTitle.trim();
        String filename = baseTitle + "_" + LocalDateTime.now().format(EXPORT_TIME_FORMATTER) + ".xlsx";
        WebFileDownloadUtils.applyAttachmentHeaders(response, filename, XLSX_CONTENT_TYPE);
        String effectiveSheet = sheetName == null || sheetName.isBlank() ? "Sheet1" : sheetName;
        try (ExcelWriter writer = FastExcel.write(response.getOutputStream(), headClass)
                .autoCloseStream(false)
                .registerWriteHandler(new LongestMatchColumnWidthStyleStrategy())
                .build()) {
            WriteSheet sheet = FastExcel.writerSheet(effectiveSheet).build();
            boolean wroteAny = false;
            while (true) {
                List<T> batch = batchSupplier.get();
                if (batch == null || batch.isEmpty()) {
                    break;
                }
                writer.write(batch, sheet);
                wroteAny = true;
            }
            if (!wroteAny) {
                writer.write(List.of(), sheet);
            }
        } catch (IOException e) {
            resetResponseIfUncommitted(response);
            throw new BizException("流式导出 Excel 文件流失败: " + e.getMessage());
        } catch (RuntimeException e) {
            resetResponseIfUncommitted(response);
            throw e;
        }
    }

    /**
     * 将数据列表流式写出至任意输出流（不主动关闭调用方传入的 OutputStream）
     */
    public static <T> void writeToStream(
            OutputStream outputStream,
            String sheetName,
            Class<T> headClass,
            List<T> dataList) {
        Objects.requireNonNull(outputStream, "输出流不能为空");
        FastExcel.write(outputStream, headClass)
                .autoCloseStream(false)
                .registerWriteHandler(new LongestMatchColumnWidthStyleStrategy())
                .sheet(sheetName == null || sheetName.isBlank() ? "Sheet1" : sheetName)
                .doWrite(dataList);
    }

    /**
     * 将数据列表流式写出至本地 .xlsx 文件（自动确保父目录存在）
     */
    public static <T> Path writeToFile(
            Path targetFile,
            String sheetName,
            Class<T> headClass,
            List<T> dataList) {
        FileUtils.ensureParentDir(targetFile);
        FastExcel.write(targetFile.toFile(), headClass)
                .registerWriteHandler(new LongestMatchColumnWidthStyleStrategy())
                .sheet(sheetName == null || sheetName.isBlank() ? "Sheet1" : sheetName)
                .doWrite(dataList);
        return targetFile;
    }

    /**
     * 流式同步读取中小型 Excel 数据列表（适合数千行以内；数万行以上请改用 {@link #readBatch} 防 OOM）
     */
    public static <T> List<T> readSync(InputStream inputStream, Class<T> headClass) {
        try {
            return FastExcel.read(inputStream).head(headClass).sheet().doReadSync();
        } catch (Exception e) {
            throw new BizException("解析导入 Excel 文件失败，请检查模板格式是否正确: " + e.getMessage());
        }
    }

    /**
     * 大文件分批流式读取 Excel：每累积 {@code batchSize} 条记录即回调 {@code batchConsumer} 并立即释放内存，
     * 适合万级/十万级批量导入场景（如每 500 行批量入库）。
     *
     * @param inputStream   Excel 输入流
     * @param headClass     行数据映射模型类
     * @param batchSize     单批消费条数（<= 0 时默认 500）
     * @param batchConsumer 每批数据消费回调
     * @return 累计读取并消费的总行数
     */
    public static <T> long readBatch(
            InputStream inputStream,
            Class<T> headClass,
            int batchSize,
            Consumer<List<T>> batchConsumer) {
        Objects.requireNonNull(inputStream, "Excel 输入流不能为空");
        Objects.requireNonNull(batchConsumer, "分批消费回调不能为空");
        int effectiveBatch = batchSize > 0 ? batchSize : DEFAULT_BATCH_SIZE;
        @SuppressWarnings("unchecked")
        List<T>[] bufferHolder = new List[]{new ArrayList<>(effectiveBatch)};
        long[] totalCount = {0L};

        try {
            FastExcel.read(inputStream, headClass, new ReadListener<T>() {
                @Override
                public void invoke(T data, AnalysisContext context) {
                    if (data != null) {
                        bufferHolder[0].add(data);
                        totalCount[0]++;
                        if (bufferHolder[0].size() >= effectiveBatch) {
                            List<T> batch = bufferHolder[0];
                            bufferHolder[0] = new ArrayList<>(effectiveBatch);
                            batchConsumer.accept(batch);
                        }
                    }
                }

                @Override
                public void doAfterAllAnalysed(AnalysisContext context) {
                    if (!bufferHolder[0].isEmpty()) {
                        List<T> batch = bufferHolder[0];
                        bufferHolder[0] = new ArrayList<>(0);
                        batchConsumer.accept(batch);
                    }
                }
            }).sheet().doRead();
            return totalCount[0];
        } catch (BizException ex) {
            throw ex;
        } catch (Exception e) {
            // FastExcel 会将 ReadListener 回调抛出的 BizException 包装进 ExcelAnalysisException，此处精准解包保留原业务错误码
            if (e.getCause() instanceof BizException biz) {
                throw biz;
            }
            throw new BizException("分批解析导入 Excel 文件失败: " + e.getMessage());
        }
    }
}
