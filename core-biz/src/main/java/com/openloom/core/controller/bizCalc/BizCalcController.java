package com.openloom.core.controller.bizCalc;

import com.openloom.core.domain.bizCalc.BizCalcPreviewQuery;
import com.openloom.core.domain.bizCalc.BizCalcRecalcQuery;
import com.openloom.core.domain.bizCalc.BizCalcRunResult;
import com.openloom.core.service.bizCalc.IBizCalcService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;

/**
 * 业务数据字段计算运行时接口：试算（只读）与单条重算（写库留痕）。
 * <p>两者都面向表单运行态，不挂管理端权限码；业务动态权限码（biz:data:{businessId}:page|get|flowEdit）与
 * 数据行可见性由服务层按模型归属校验（重算要求流程编辑权，分享上下文仅允许试算声明集内模型）。</p>
 */
@Controller
@Mapping("/bizCalc")
@Post
@XSlf4j
public class BizCalcController {
    @Inject
    private IBizCalcService bizCalcService;

    /**
     * 计算试算：按表单当前值只读求值，返回逐字段结果与试算令牌（提交时用于差异确认）
     */
    @Mapping("/preview")
    public BizCalcRunResult preview(BizCalcPreviewQuery query) {
        return bizCalcService.preview(query);
    }

    /**
     * 单条重算：按字段配置重算目标字段并写库留痕（不重算未列出的计算字段）
     */
    @Mapping("/recalc")
    public BizCalcRunResult recalc(BizCalcRecalcQuery query) {
        return bizCalcService.recalc(query);
    }
}
