package com.openloom.core.controller.onlineComp;

import com.openloom.common.annotation.Log;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.annotation.auth.SuperAdmin;
import com.openloom.core.domain.onlineComp.SysOnlineCompDTO;
import com.openloom.core.domain.onlineComp.SysOnlineCompListDTO;
import com.openloom.core.service.onlineComp.IOnlineCompService;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;

/**
 * 在线组件
 *
 */
@Controller
@Mapping("/onlineComp")
@Post
public class OnlineCompController {
    /**
     * 在线组件服务
     */
    @Inject
    protected IOnlineCompService onlineCompService;

    /**
     * 查询列表
     *
     * @param query 查询条件
     * @return 列表
     */
    @Mapping("/list")
    @SuperAdmin
    public Object list(SysOnlineCompListDTO query) {
        return onlineCompService.getList(query);
    }

    /**
     * 查询详情
     *
     * @param id 组件 ID
     * @return 详情
     */
    @Mapping("/getById")
    @SuperAdmin
    public Object getById(@NotNull(message = "id不能为空") Long id) {
        return onlineCompService.getById(id);
    }

    /**
     * 保存草稿（源码与编译产物同时入库）
     *
     * @param dto 组件信息
     * @return 组件 ID
     */
    @Mapping("/saveDraft")
    @Log(module = "在线组件", businessType = BusinessType.ADD_OR_UPDATE)
    @SuperAdmin
    public Object saveDraft(SysOnlineCompDTO dto) {
        return onlineCompService.saveDraft(dto);
    }

    /**
     * 发布组件（草稿内容冻结为新版本）
     *
     * @param id 组件 ID
     * @return 新版本号；0=无变更
     */
    @Mapping("/publish")
    @Log(module = "在线组件", businessType = BusinessType.UPDATE)
    @SuperAdmin
    public Object publish(@NotNull(message = "id不能为空") Long id) {
        return onlineCompService.publish(id);
    }

    /**
     * 查询版本历史（分页）
     *
     * @param id       组件 ID
     * @param pageNum  页码
     * @param pageSize 每页条数
     * @return 版本列表
     */
    @Mapping("/getVersions")
    @SuperAdmin
    public Object getVersions(@NotNull(message = "id不能为空") Long id,
                              @NotNull(message = "页码不能为空") Integer pageNum,
                              @NotNull(message = "每页条数不能为空") Integer pageSize) {
        return onlineCompService.getVersions(id, pageNum, pageSize);
    }

    /**
     * 查询版本内容（版本对比用）
     *
     * @param id      组件 ID
     * @param version 版本号；不传=当前草稿（无草稿时取当前生效内容）
     * @return 版本内容
     */
    @Mapping("/getVersionContent")
    @SuperAdmin
    public Object getVersionContent(@NotNull(message = "id不能为空") Long id, Integer version) {
        return onlineCompService.getVersionContent(id, version);
    }

    /**
     * 恢复历史版本为当前生效内容（草稿保留不动）
     *
     * @param id      组件 ID
     * @param version 版本号
     */
    @Mapping("/restoreVersion")
    @Log(module = "在线组件", businessType = BusinessType.UPDATE)
    @SuperAdmin
    public void restoreVersion(@NotNull(message = "id不能为空") Long id,
                               @NotNull(message = "版本号不能为空") Integer version) {
        onlineCompService.restoreVersion(id, version);
    }

    /**
     * 删除历史版本（当前生效版本不允许删除）
     *
     * @param id      组件 ID
     * @param version 版本号
     */
    @Mapping("/deleteVersion")
    @Log(module = "在线组件", businessType = BusinessType.DELETE)
    @SuperAdmin
    public void deleteVersion(@NotNull(message = "id不能为空") Long id,
                              @NotNull(message = "版本号不能为空") Integer version) {
        onlineCompService.deleteVersion(id, version);
    }

    /**
     * 查询组件引用（当前生效、草稿与历史版本）
     *
     * @param id 组件 ID
     * @return 引用清单与阻断统计
     */
    @Mapping("/references")
    @SuperAdmin
    public Object references(@NotNull(message = "id不能为空") Long id) {
        return onlineCompService.getReferences(id);
    }

    /**
     * 启用/停用
     *
     * @param id     组件 ID
     * @param enable 是否启用
     */
    @Mapping("/setEnable")
    @Log(module = "在线组件", businessType = BusinessType.UPDATE)
    @SuperAdmin
    public void setEnable(@NotNull(message = "id不能为空") Long id,
                         @NotNull(message = "是否启用不能为空") Boolean enable) {
        onlineCompService.setEnable(id, enable);
    }

    /**
     * 删除
     *
     * @param id 组件 ID
     */
    @Mapping("/delete")
    @Log(module = "在线组件", businessType = BusinessType.DELETE)
    @SuperAdmin
    public void delete(@NotNull(message = "id不能为空") Long id) {
        onlineCompService.remove(id);
    }

    /**
     * 查询已发布物料元数据（设计器与运行时使用，登录即可）
     *
     * @return 物料元数据列表
     */
    @Mapping("/materials")
    public Object materials() {
        return onlineCompService.getMaterials();
    }

    /**
     * 查询已发布产物（页面运行时使用，登录即可）
     *
     * @param code     组件编码
     * @param platform 平台（pc/mobile）
     * @return 编译产物
     */
    @Mapping("/artifact")
    public Object artifact(@NotBlank(message = "组件编码不能为空") String code,
                           @NotBlank(message = "平台不能为空") String platform) {
        return onlineCompService.getArtifact(code, platform);
    }

    /**
     * 查询草稿产物（设计器预览使用，仅平台级角色可调用）
     *
     * @param code     组件编码
     * @param platform 平台（pc/mobile）
     * @return 编译产物
     */
    @Mapping("/draftArtifact")
    @SuperAdmin
    public Object draftArtifact(@NotBlank(message = "组件编码不能为空") String code,
                                @NotBlank(message = "平台不能为空") String platform) {
        return onlineCompService.getDraftArtifact(code, platform);
    }
}
