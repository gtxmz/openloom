package com.openloom.core.excel;

import cn.hutool.core.date.DatePattern;
import cn.hutool.core.date.DateUtil;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.ValidUtils;
import com.openloom.core.excel.read.ExcelReader;
import com.openloom.core.excel.write.ExcelStyles;
import com.openloom.core.excel.write.ExcelWorkbook;
import lombok.Getter;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.NonNull;
import org.noear.solon.core.handle.Context;
import org.noear.solon.core.handle.UploadedFile;
import org.noear.solon.web.sse.SseEmitter;
import org.noear.solon.web.sse.SseEvent;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@XSlf4j
public class ExcelUtils {
    /**
     * 每个sheet的容量，即超过60000时就会把数据分sheet
     */
    private static final int PAGE_SIZE = 60_000;
    @Getter
    private static final ScopedValue<SseEmitter> sseEmitter = ScopedValue.newInstance();

    public enum SseMsgType {
        MSG, PROCESS, ERROR, SUCCESS, WARN
    }

    @NonNull
    private static SseEmitter getEmitter() {
        try {
            var emitter = sseEmitter.get();
            AssertUtils.notNull(emitter, "sseEmitter不能为空");
            return emitter;
        } catch (IllegalStateException _) {
            throw new ArgumentException("sseEmitter不能为空");
        }
    }

    public static void sendSseMsg(String msg) {
        sendSseMsg(msg, SseMsgType.MSG, IdUtils.getId().toString());
    }

    public static void sendSseMsg(String msg, SseMsgType type) {
        sendSseMsg(msg, type, IdUtils.getId().toString());
    }

    /**
     * 发送SSE消息（发送失败时补发错误帧并显式结束发送器，避免连接挂到服务端超时）
     */
    public static void sendSseMsg(String msg, SseMsgType type, String id) {
        var emitter = getEmitter();
        try {
            // 将消息内容进行Base64编码，前端再解码，否则若消息中有换行符会导致前端收不到换行符之后的消息内容
            emitter.send(new SseEvent().data(msg == null ? "" : Base64.getEncoder().encodeToString(msg.getBytes()))
                    .name(type == null ? SseMsgType.MSG.name() : type.name()).id(id));
        } catch (IOException | IllegalStateException e) {
            log.error("发送SSE消息失败，type={}，id={}，已显式结束本次SSE响应", type, id, e);
            sendErrorQuietly(emitter, "消息发送失败：" + (msg == null ? "" : msg));
            completeQuietly(emitter);
        }
    }

    /**
     * 尽力补发一条错误帧（通道已断时静默失败）
     *
     * @param emitter SSE发送器
     * @param message 错误消息
     */
    private static void sendErrorQuietly(SseEmitter emitter, String message) {
        try {
            emitter.send(new SseEvent()
                    .data(Base64.getEncoder().encodeToString(message.getBytes()))
                    .name(SseMsgType.ERROR.name()));
        } catch (Throwable ignored) {
            //通道已不可用：错误帧发不出去属于预期，错误信息以上面的 error 日志为准
        }
    }

    /**
     * 结束SSE发送器（静默：失败仅记日志）
     *
     * @param emitter SSE发送器
     */
    private static void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (Throwable e) {
            log.debug("结束SSE发送器失败：{}", e.getMessage());
        }
    }

    /**
     * 导出list为excel到当前http请求中，不指定类型，以list的首个数据的类型做判断
     */
    public static void exportExcel(List<?> data, String fileName) {
        if (ListUtils.isEmpty(data) || data.getFirst() == null) {
            throw new ArgumentException("数据内容不能为空！");
        }
        exportExcel(data, fileName, data.getFirst().getClass());
    }

    /**
     * 导出list为excel到当前http请求中，指定类型
     */
    public static void exportExcel(List<?> data, String fileName, Class<?> excelClass) {
        exportExcel(Context.current(), null, data, fileName, excelClass);
    }

    /**
     * 导出list到指定流，不指定类型，以list的首个数据的类型做判断
     */
    public static void exportExcel(OutputStream ops, List<?> data, String fileName) {
        if (ListUtils.isEmpty(data) || data.getFirst() == null) {
            throw new ArgumentException("数据内容不能为空！");
        }
        exportExcel(null, ops, data, fileName, data.getFirst().getClass());
    }

    /**
     * 导出list到指定流，指定类型
     */
    public static void exportExcel(OutputStream ops, List<?> data, String fileName, Class<?> excelClass) {
        exportExcel(null, ops, data, fileName, excelClass);
    }

    /**
     * Excel导入，直接转成list，适合数据量不大的场景
     *
     * @param file  前端上传的文件对象
     * @param clazz 转成的对象类型
     * @return 数据列表
     */
    public static <T> List<T> importExcel(UploadedFile file, Class<T> clazz) {
        if (file == null) {
            throw new ArgumentException("未获取到文件！");
        }
        InputStream s = file.getContent();
        if (s == null) {
            throw new ArgumentException("获取文件流失败");
        }
        return importExcel(s, clazz);
    }

    /**
     * Excel导入，直接转成list，适合数据量不大的场景
     *
     * @param is    数据流
     * @param clazz 转成的对象类型
     * @return 数据列表
     */
    public static <T> List<T> importExcel(InputStream is, Class<T> clazz) {
        var list = ExcelReader.read(is, clazz);
        ValidUtils.check(list);
        return list;
    }

    /**
     * Excel导入，分批保存，适合大数据量导入的场景
     *
     * @param file       前端上传的文件对象
     * @param clazz      转成的对象类型
     * @param batchCount 定义多少条数据作为一批
     * @param listener   数据保存的回调
     */
    public static <T> void importExcel(UploadedFile file, Class<T> clazz, int batchCount, ExcelDataSave<T> listener) {
        if (file == null) {
            throw new ArgumentException("未获取到文件！");
        }
        InputStream s = file.getContent();
        if (s == null) {
            throw new ArgumentException("获取文件流失败");
        }
        importExcel(s, clazz, batchCount, listener);
    }

    /**
     * Excel导入，分批保存，适合大数据量导入的场景
     *
     * @param is         数据流
     * @param clazz      转成的对象类型
     * @param batchCount 定义多少条数据作为一批
     * @param listener   数据保存的回调
     */
    public static <T> void importExcel(InputStream is, Class<T> clazz, int batchCount, ExcelDataSave<T> listener) {
        //行号偏移：满批校验后累加，尾部不足一批校验时沿用上一批偏移（校验文案按数据行序号给出）
        int[] offset = {0};
        ExcelReader.read(is, clazz, batchCount, batch -> {
            ValidUtils.check(batch, offset[0]);
            listener.saveData(batch);
            if (batch.size() >= batchCount) {
                offset[0] += batchCount;
            }
        });
    }

    /**
     * 导出excel
     *
     * <p>内容型字段的 HTML 文本原样写入单元格（{@link com.openloom.core.domain.msg.OutputChannel#EXCEL}
     * 恒等放行）：单元格为文本呈现、HTML 不执行，转义反而破坏保真；
     * CSV 公式注入（=cmd| 开头）是另一类议题，不在此处处理。</p>
     *
     * @param data       需要导出的数据集
     * @param fileName   需要导出的excel名
     * @param excelClass 需要导出的excel表头实体
     */
    protected static void exportExcel(Context context, OutputStream ops, List<?> data, String fileName, Class<?> excelClass) {
        long exportStartTime = System.currentTimeMillis();
        log.info("导出Size: {}条。", data.size());
        // 把查询到的数据按设置的sheet的容量进行切割
        List<? extends List<?>> lists = ListUtils.splitList(data, PAGE_SIZE);
        if (context == null) {
            exportToStream(ops, lists, fileName, excelClass, exportStartTime);
            return;
        }
        exportToResponse(context, lists, fileName, excelClass, data.size(), exportStartTime);
    }

    /**
     * 写出到调用方给定的流（无响应头语义，失败直接抛给调用方）
     *
     * @param ops            目标输出流
     * @param lists          按sheet切分后的数据
     * @param fileName       文件名
     * @param excelClass     表头实体类型
     * @param exportStartTime 导出开始时间
     */
    private static void exportToStream(OutputStream ops, List<? extends List<?>> lists, String fileName,
                                       Class<?> excelClass, long exportStartTime) {
        try (var workbook = new ExcelWorkbook(formatExcel())) {
            writeSheets(workbook, lists, fileName, excelClass);
            workbook.writeTo(ops);
        } catch (IOException e) {
            log.error("导出失败（写出目标流异常），fileName={}，sheet数={}", fileName, lists.size(), e);
            throw new BusinessException("导出失败：写出文件异常");
        }
        log.info("导出完成，耗时: {}ms", System.currentTimeMillis() - exportStartTime);
    }

    /**
     * 写出到HTTP响应：先写临时文件，成功后再下发响应头并一次性输出。
     * <p>响应头一旦发出就无法再用状态码表达失败，因此把「生成内容」与「下发」拆开：
     * 生成阶段失败时抛出业务异常，由全局异常处理返回标准错误体，前端不会再拿到截断的xlsx。</p>
     *
     * @param context         http上下文
     * @param lists           按sheet切分后的数据
     * @param fileName        文件名
     * @param excelClass      表头实体类型
     * @param rows            数据行数（失败日志用）
     * @param exportStartTime 导出开始时间
     */
    private static void exportToResponse(Context context, List<? extends List<?>> lists, String fileName,
                                         Class<?> excelClass, int rows, long exportStartTime) {
        Path tempFile = null;
        //响应头是否已下发：一旦下发就无法再用状态码表达失败，只能记录日志
        boolean headSent = false;
        try {
            tempFile = Files.createTempFile("openloom-export-", ".xlsx");
            try (var workbook = new ExcelWorkbook(formatExcel())) {
                writeSheets(workbook, lists, fileName, excelClass);
                workbook.writeTo(tempFile.toFile());
            }
            //内容已完整生成：此时才下发响应头并输出
            setHead(context, fileName + DateUtil.format(new Date(), DatePattern.PURE_DATETIME_PATTERN));
            headSent = true;
            try (var input = Files.newInputStream(tempFile)) {
                var output = context.outputStream();
                input.transferTo(output);
                output.flush();
            }
            context.setRendered(true);
            log.info("导出完成，耗时: {}ms，sheet数：{}", System.currentTimeMillis() - exportStartTime, lists.size());
        } catch (IOException | RuntimeException e) {
            log.error("导出失败，fileName={}，数据行数={}，sheet数={}，响应头已下发={}",
                    fileName, rows, lists.size(), headSent, e);
            if (!headSent) {
                //生成阶段失败：响应头未下发，返回标准错误体
                throw new BusinessException("导出失败，请稍后重试或联系管理员查看服务端日志");
            }
            //输出阶段失败（多为客户端断开）：无法再写错误体，仅记录日志
        } catch (Error e) {
            log.error("导出失败（严重错误），fileName={}，数据行数={}，sheet数={}，响应头已下发={}",
                    fileName, rows, lists.size(), headSent, e);
            throw e;
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (Throwable e) {
                    log.warn("删除导出临时文件失败：{}", e.getMessage());
                }
            }
        }
    }

    /**
     * 按sheet写入数据
     *
     * @param workbook   工作簿
     * @param lists      按sheet切分后的数据
     * @param fileName   文件名（sheet名以文件名+序号命名）
     * @param excelClass 表头实体类型
     */
    private static void writeSheets(ExcelWorkbook workbook, List<? extends List<?>> lists, String fileName,
                                    Class<?> excelClass) {
        for (int i = 1; i <= lists.size(); ++i) {
            var sheet = workbook.createModelSheet(fileName + i, excelClass,
                    ExcelWorkbook.DEFAULT_COLUMN_WIDTH_UNITS);
            sheet.write(lists.get(i - 1));
        }
    }

    /**
     * 设置Excel的格式
     *
     * @return 格式化后的Excel
     */
    protected static ExcelStyles formatExcel() {
        return formatExcel(10, true);
    }

    /**
     * 设置Excel的格式
     *
     * @param headFontSize 表头字号
     * @return 格式化后的Excel
     */
    public static ExcelStyles formatExcel(int headFontSize) {
        return formatExcel(headFontSize, true);
    }

    /**
     * 设置Excel的格式
     *
     * @param headFontSize 表头字号
     * @param wrapped      内容单元格是否自动换行
     * @return 格式化后的Excel
     */
    public static ExcelStyles formatExcel(int headFontSize, boolean wrapped) {
        return new ExcelStyles(headFontSize, wrapped);
    }

    /**
     * 设置响应头
     *
     * @param context  http请求上下文
     * @param fileName 文件名字
     */
    protected static void setHead(Context context, String fileName) {
        context.contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        context.charset("utf-8");
        // 这里URLEncoder.encode可以防止中文乱码
        fileName = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replaceAll("\\+", "%20");
        context.headerAdd("Content-disposition", "attachment;filename*=utf-8''" + fileName + ".xlsx");
    }
}
