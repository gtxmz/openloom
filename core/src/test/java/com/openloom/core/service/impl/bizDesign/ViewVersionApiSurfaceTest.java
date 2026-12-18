package com.openloom.core.service.impl.bizDesign;

import com.openloom.core.controller.bizDesign.BizDesignController;
import com.openloom.core.domain.bizDesign.SysBizViewDTO;
import com.openloom.core.service.bizDesign.IBizDesignService;
import org.junit.jupiter.api.Test;
import org.noear.solon.data.annotation.Transaction;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import com.openloom.core.service.impl.bizDesign.BizDesignService;
import com.openloom.core.service.impl.task.TaskService;

/**
 * 视图版本写入口形状的防回退测试
 *
 * <p>历史版本行内容不允许被直接改写：旧的 saveViewVersion 通道（历史版本编辑后覆盖版本行）
 * 已从服务与控制器移除，历史内容只能通过「保存为新版本」生成新行；恢复/删除是独立入口。
 * 三处写操作都必须带事务，避免主表与版本表/引用反向表出现半写状态。</p>
 */
class ViewVersionApiSurfaceTest {

    @Test
    void legacyHistoryRewriteChannelIsRemoved() {
        assertThrows(NoSuchMethodException.class, () -> IBizDesignService.class.getMethod(
                "saveViewVersion", Long.class, Integer.class, String.class, String.class));
        assertThrows(NoSuchMethodException.class, () -> BizDesignController.class.getMethod(
                "saveViewVersion", Long.class, Integer.class, String.class, String.class));
        assertDoesNotThrow(() -> IBizDesignService.class.getMethod("restoreViewVersion", Long.class, Integer.class));
        assertDoesNotThrow(() -> IBizDesignService.class.getMethod("deleteViewVersion", Long.class, Integer.class));
        //整视图删除独立于版本删除：删主行同时删全部版本行，不能退化成只删当前版本
        assertDoesNotThrow(() -> IBizDesignService.class.getMethod("deleteView", Long.class));
        assertDoesNotThrow(() -> BizDesignController.class.getMethod("deleteView", Long.class));
    }

    @Test
    void viewWriteEntriesStayTransactional() throws Exception {
        assertNotNull(BizDesignService.class.getMethod("addOrUpdateView", SysBizViewDTO.class)
                .getAnnotation(Transaction.class), "addOrUpdateView 缺事务：主表与版本行快照可能半写");
        assertNotNull(BizDesignService.class.getMethod("saveViewAsNewVersion", SysBizViewDTO.class)
                .getAnnotation(Transaction.class), "saveViewAsNewVersion 缺事务：版本行与主表切换可能半写");
        assertNotNull(BizDesignService.class.getMethod("restoreViewVersion", Long.class, Integer.class)
                .getAnnotation(Transaction.class), "restoreViewVersion 缺事务：生效指针与引用重建可能半写");
        assertNotNull(BizDesignService.class.getMethod("deleteViewVersion", Long.class, Integer.class)
                .getAnnotation(Transaction.class), "deleteViewVersion 缺事务：版本行删除与引用重建可能半写");
        assertNotNull(BizDesignService.class.getMethod("deleteView", Long.class)
                .getAnnotation(Transaction.class), "deleteView 缺事务：主行与版本行删除可能半写");
    }

    /**
     * 删除视图必须留业务日志：删除是不可逆操作，事后追责/回溯依赖 sys_log
     */
    @Test
    void viewDeleteIsLogged() throws Exception {
        var log = BizDesignController.class.getMethod("deleteView", Long.class)
                .getAnnotation(com.openloom.common.annotation.Log.class);
        assertNotNull(log, "deleteView 缺 @Log：删除视图不会留下业务日志");
        org.junit.jupiter.api.Assertions.assertEquals(
                com.openloom.common.domain.common.BusinessType.DELETE, log.businessType());
    }

    @Test
    void taskVersionRetentionStaysTwenty() throws Exception {
        var field = TaskService.class.getDeclaredField("MAX_TASK_VERSIONS");
        field.setAccessible(true);
        org.junit.jupiter.api.Assertions.assertEquals(20, field.get(null),
                "任务脚本版本保留上限必须为 20：超出会无界增长");
    }
}
