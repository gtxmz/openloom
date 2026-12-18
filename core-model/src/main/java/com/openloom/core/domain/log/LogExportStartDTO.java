package com.openloom.core.domain.log;

import lombok.Data;
import org.noear.solon.validation.annotation.Pattern;

import java.io.Serializable;

/**
 * 进程日志导出启动参数
 */
@Data
public class LogExportStartDTO implements Serializable {
    /**
     * 起始日期（必填，yyyy-MM-dd）
     */
    @Pattern(value = "^\\d{4}-\\d{2}-\\d{2}$", message = "起始日期格式必须为 yyyy-MM-dd")
    private String dateFrom;
    /**
     * 结束日期（必填，yyyy-MM-dd）
     */
    @Pattern(value = "^\\d{4}-\\d{2}-\\d{2}$", message = "结束日期格式必须为 yyyy-MM-dd")
    private String dateTo;
}
