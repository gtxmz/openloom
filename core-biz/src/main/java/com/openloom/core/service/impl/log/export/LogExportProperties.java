package com.openloom.core.service.impl.log.export;

import com.openloom.common.constant.ConfigKey;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

/**
 * 进程日志导出配置（启动期配置，带默认值，便于无容器单测直接 new）
 */
@Component
public class LogExportProperties {
    @Inject("${" + ConfigKey.LOG_EXPORT_MAX_RANGE_DAYS + ":31}")
    private int maxRangeDays = 31;
    @Inject("${" + ConfigKey.LOG_EXPORT_KEEP_HOURS + ":24}")
    private int keepHours = 24;
    @Inject("${" + ConfigKey.LOG_EXPORT_TMP_DIR + ":}")
    private String tmpDir = "";
    @Inject("${" + ConfigKey.LOG_EXPORT_MAX_TOTAL_BYTES + ":8589934592}")
    private long maxTotalBytes = 8L * 1024 * 1024 * 1024;

    public int getMaxRangeDays() {
        return maxRangeDays;
    }

    public void setMaxRangeDays(int maxRangeDays) {
        this.maxRangeDays = maxRangeDays;
    }

    public int getKeepHours() {
        return keepHours;
    }

    public void setKeepHours(int keepHours) {
        this.keepHours = keepHours;
    }

    public String getTmpDir() {
        return tmpDir;
    }

    public void setTmpDir(String tmpDir) {
        this.tmpDir = tmpDir;
    }

    public long getMaxTotalBytes() {
        return maxTotalBytes;
    }

    public void setMaxTotalBytes(long maxTotalBytes) {
        this.maxTotalBytes = maxTotalBytes;
    }
}
