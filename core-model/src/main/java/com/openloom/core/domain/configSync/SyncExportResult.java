package com.openloom.core.domain.configSync;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 离线包导出结果：返回托管文件 ID 与文件名，前端据此在新窗口直下。
 */
@Data
public class SyncExportResult {
    /**
     * 导出文件 ID（文件服务托管）
     */
    private Long fileId;
    /**
     * 导出文件名
     */
    private String fileName;
    /**
     * 包内对象行数
     */
    private int objectCount;
    /**
     * 包内对象构成（按对象类型汇总的行数，同步记录留痕用）
     */
    private List<SyncExportObject> objects = new ArrayList<>();
    /**
     * 结果说明
     */
    private String message;
}
