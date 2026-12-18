package com.openloom.core.domain.flow;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 待办任务实体默认值：新建任务恒为未读（数据库 is_read 列由 codefirst 生成且无 DEFAULT，insert 依赖该初值）
 */
class SysFlowTaskEntityTest {

    /**
     * 新建任务默认未读且无查看时间
     */
    @Test
    void newTaskStartsUnread() {
        var task = new SysFlowTaskEntity();
        assertEquals(Boolean.FALSE, task.getIsRead(), "新建任务默认未读");
        assertNull(task.getReadTime(), "新建任务无查看时间");
    }
}
