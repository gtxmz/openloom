package com.openloom.core.service.impl.bizData;

import com.openloom.core.service.bizData.IBizDataService.CancelChannel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 流程删除的渠道判定（纯逻辑部分）。
 *
 * <p>判定结果决定 cancelDraft 的清理范围：DRAFT 只清草稿行；DELETE 清删除申请行与流程痕迹、保留业务行；
 * EDIT 清编辑暂存与流程痕迹、保留业务行旧值；CREATED 在删除流程痕迹的同时删除业务行。</p>
 *
 * <p>分支顺序不可调换：发起草稿行、删除申请行与编辑暂存行理论上互斥，但按 DRAFT → DELETE → EDIT
 * 的固定顺序判定，与 discardInstanceFormData 的清理口径一致；三者都不存在时才是「新增已入库」。</p>
 */
class BizDataCancelChannelTest {

    @Test
    void channelBranchMatrix() {
        assertEquals(CancelChannel.DRAFT, BizDataInstanceEditService.resolveCancelChannel(true, false, false),
                "存在活跃草稿行=新增未入库");
        assertEquals(CancelChannel.DELETE, BizDataInstanceEditService.resolveCancelChannel(false, true, false),
                "无草稿行、有删除申请=删除流程（业务行保留）");
        assertEquals(CancelChannel.EDIT, BizDataInstanceEditService.resolveCancelChannel(false, false, true),
                "无草稿/删除行、有编辑暂存=编辑流程");
        assertEquals(CancelChannel.CREATED, BizDataInstanceEditService.resolveCancelChannel(false, false, false),
                "三者都无=新增已入库（延迟入库模式下退回态仍走草稿行分支）");
        assertEquals(CancelChannel.DRAFT, BizDataInstanceEditService.resolveCancelChannel(true, true, true),
                "草稿行优先：与未生效数据清理口径一致");
        assertEquals(CancelChannel.DELETE, BizDataInstanceEditService.resolveCancelChannel(false, true, true),
                "删除申请优先于编辑暂存（两种流程互斥，防御性排序）");
    }
}
