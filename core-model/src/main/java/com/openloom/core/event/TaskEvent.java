package com.openloom.core.event;

import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.task.SysTaskDTO;
import org.jspecify.annotations.NonNull;

public record TaskEvent(
        @NonNull BusinessType type,
        @NonNull SysTaskDTO task,
        boolean runOnce
) {
    public TaskEvent(
            @NonNull BusinessType type,
            @NonNull SysTaskDTO task
    ) {
        this(type, task, false);
    }
}
