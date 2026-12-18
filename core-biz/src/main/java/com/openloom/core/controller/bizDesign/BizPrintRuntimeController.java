package com.openloom.core.controller.bizDesign;

import com.openloom.core.domain.bizDesign.BizPrintRenderDataDTO;
import com.openloom.core.domain.bizDesign.SysBizPrintTemplateDTO;
import com.openloom.core.service.bizDesign.IBizDesignService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;

import java.util.List;

/**
 * 打印模板运行态接口：业务用户打开表单（预检可用模板）与打印单据时使用，不能限定超管。
 * <p>模板的增删改、绑定、版本等设计态接口仍在 {@link BizDesignController}（超管）；
 * 渲染数据复用业务数据详情读取，数据范围过滤与详情页一致。</p>
 */
@Controller
@Mapping("/bizDesign")
public class BizPrintRuntimeController {

    @Inject
    private IBizDesignService bizDesignService;

    /**
     * 业务下全部启用的打印模板（模板发现第三级回退）
     *
     * @param businessId 业务ID
     * @return 模板列表
     */
    @Mapping("/getPrintTemplateList")
    public List<SysBizPrintTemplateDTO> getPrintTemplateList(Long businessId) {
        return bizDesignService.getPrintTemplateList(businessId);
    }

    /**
     * 流程/节点已绑定的打印模板（模板发现前两级）
     *
     * @param refType 绑定类型（NODE/FLOW）
     * @param refId   绑定对象（节点为 workflowId:nodeId，流程为 workflowId）
     * @return 模板列表
     */
    @Mapping("/getBoundPrintTemplates")
    public List<SysBizPrintTemplateDTO> getBoundPrintTemplates(String refType, String refId) {
        return bizDesignService.getBoundPrintTemplates(refType, refId);
    }

    /**
     * 按模板渲染打印数据
     *
     * @param templateId 模板ID
     * @param dataId     业务数据ID
     * @return 渲染数据
     */
    @Mapping("/renderPrintData")
    public BizPrintRenderDataDTO renderPrintData(Long templateId, Long dataId) {
        return bizDesignService.renderPrintData(templateId, dataId);
    }
}
