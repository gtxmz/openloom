package com.openloom.core.constant;

/**
 * 文件来源：区分业务文件与系统内部文件，系统内部文件不参与文件管理列表
 */
public final class FileSource {
    /**
     * 业务文件（用户上传、业务生成），文件来源为空时按此处理
     */
    public static final String BIZ = "BIZ";
    /**
     * 访问日志正文文件
     */
    public static final String LOG_ACCESS = "LOG_ACCESS";
    /**
     * 操作日志正文文件
     */
    public static final String LOG_OP = "LOG_OP";
    /**
     * 请求外部接口日志正文文件
     */
    public static final String LOG_REQ = "LOG_REQ";
    /**
     * MCP 工具调用日志正文文件
     */
    public static final String LOG_MCP = "LOG_MCP";
    /**
     * 数据流运行样例正文文件
     */
    public static final String LOG_DF = "LOG_DF";
    /**
     * 进程日志导出压缩包
     */
    public static final String LOG_EXPORT = "LOG_EXPORT";

    private FileSource() {
    }
}
