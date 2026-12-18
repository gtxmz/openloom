package com.openloom.core.service.onlineComp;

import com.openloom.core.domain.onlineComp.OnlineCompArtifactDTO;
import com.openloom.core.domain.onlineComp.OnlineCompMaterialDTO;
import com.openloom.core.domain.onlineComp.OnlineCompRefsDTO;
import com.openloom.core.domain.onlineComp.OnlineCompVersionContentDTO;
import com.openloom.core.domain.onlineComp.OnlineCompVersionDTO;
import com.openloom.core.domain.onlineComp.SysOnlineCompDTO;
import com.openloom.core.domain.onlineComp.SysOnlineCompListDTO;
import com.openloom.core.kernel.common.VersionListDTO;

import java.util.List;

/**
 * 在线组件服务
 *
 */
public interface IOnlineCompService {
    /**
     * 查询在线组件列表
     *
     * @param query 查询条件
     * @return 在线组件列表
     */
    List<SysOnlineCompListDTO> getList(SysOnlineCompListDTO query);

    /**
     * 查询在线组件详情（生效内容 + 草稿内容）
     *
     * @param id 组件 ID
     * @return 组件详情
     */
    SysOnlineCompDTO getById(Long id);

    /**
     * 保存草稿（设计内容写入草稿列，发布后才生效）
     *
     * @param dto 组件信息
     * @return 组件 ID
     */
    Long saveDraft(SysOnlineCompDTO dto);

    /**
     * 发布组件（草稿内容冻结为新版本）
     *
     * @param id 组件 ID
     * @return 新版本号；0=无草稿且已发布（无变更）
     */
    Integer publish(Long id);

    /**
     * 启用/停用组件
     *
     * @param id     组件 ID
     * @param enable 是否启用
     */
    void setEnable(Long id, Boolean enable);

    /**
     * 删除组件（当前生效内容或草稿被引用时阻止删除，历史版本引用不阻止）
     *
     * @param id 组件 ID
     */
    void remove(Long id);

    /**
     * 查询已发布且启用的物料元数据
     *
     * @return 物料元数据列表
     */
    List<OnlineCompMaterialDTO> getMaterials();

    /**
     * 查询已发布产物（页面运行时使用）
     *
     * @param code     组件编码
     * @param platform 平台（pc/mobile）
     * @return 编译产物
     */
    OnlineCompArtifactDTO getArtifact(String code, String platform);

    /**
     * 查询草稿产物（设计器预览使用，仅平台级角色可调用；无草稿时回退生效产物）
     *
     * @param code     组件编码
     * @param platform 平台（pc/mobile）
     * @return 编译产物
     */
    OnlineCompArtifactDTO getDraftArtifact(String code, String platform);

    /**
     * 查询版本历史（分页）
     *
     * @param id       组件 ID
     * @param pageNum  页码
     * @param pageSize 每页条数
     * @return 版本列表
     */
    VersionListDTO<OnlineCompVersionDTO> getVersions(Long id, Integer pageNum, Integer pageSize);

    /**
     * 查询版本内容（版本对比用）
     *
     * @param id      组件 ID
     * @param version 版本号；null=当前草稿（无草稿时取当前生效内容）
     * @return 版本内容
     */
    OnlineCompVersionContentDTO getVersionContent(Long id, Integer version);

    /**
     * 恢复历史版本为当前生效内容（草稿保留不动）
     *
     * @param id      组件 ID
     * @param version 版本号
     */
    void restoreVersion(Long id, Integer version);

    /**
     * 删除历史版本（当前生效版本不允许删除）
     *
     * @param id      组件 ID
     * @param version 版本号
     */
    void deleteVersion(Long id, Integer version);

    /**
     * 查询组件引用（当前生效、草稿与历史版本）
     *
     * @param id 组件 ID
     * @return 引用清单与阻断统计
     */
    OnlineCompRefsDTO getReferences(Long id);
}
