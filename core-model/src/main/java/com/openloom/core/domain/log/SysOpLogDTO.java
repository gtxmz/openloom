package com.openloom.core.domain.log;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.domain.common.BusinessType;
import lombok.Data;
import lombok.experimental.FieldNameConstants;
import com.openloom.common.annotation.JsonField;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Data
@FieldNameConstants
public class SysOpLogDTO {
    private Long id;
    private Long traceId;
    private String url;
    private String method;
    private String action;
    private String ip;
    private String queryString;
    private String body;
    /**
     * 请求头
     */
    private Map<String, List<String>> requestHeader;
    /**
     * 响应头
     */
    private Map<String,List<String>> responseHeader;
    private String result;
    /**
     * 请求体字节数（UTF-8）
     */
    private Long bodySize;
    /**
     * 响应体字节数（UTF-8）
     */
    private Long resultSize;
    /**
     * 请求体是否已转存为独立正文文件
     */
    private Boolean bodyInPayload;
    /**
     * 响应体是否已转存为独立正文文件
     */
    private Boolean resultInPayload;
    /**
     * 请求体正文文件ID（未转存时为null）
     */
    private Long bodyFileId;
    /**
     * 响应体正文文件ID（未转存时为null）
     */
    private Long resultFileId;
    private Integer resultCode;
    private String stackTrace;
    private Integer httpStatus;
    @JsonField(format = "yyyy-MM-dd HH:mm:ss.SSS")
    private LocalDateTime time;
    private Integer cost;
    private String browser;
    private BusinessType businessType;
    private String module;
    private String browserId;
    private Long userId;
    @ColumnIgnore
    private String user;
    private Boolean success;
}
