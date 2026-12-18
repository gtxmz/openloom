package com.openloom.core.service.ai;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.ai.AiSceneQuery;
import com.openloom.core.domain.ai.AiSceneSnapshotDTO;
import com.openloom.core.domain.ai.AiSceneVersionListDTO;
import com.openloom.core.domain.ai.AiSceneVersionOpDTO;
import com.openloom.core.domain.ai.SysAiSceneDTO;
import com.openloom.core.domain.ai.SysAiSceneEntity;
import com.openloom.core.domain.ai.SysAiSceneListDTO;

import java.util.List;

/**
 * AI生成场景配置服务
 */
public interface IAiSceneService {
    /**
     * 分页查询场景列表
     *
     * @param query 查询条件
     * @return 场景分页列表
     */
    EasyPageResult<SysAiSceneListDTO> getPageList(AiSceneQuery query);

    /**
     * 查询场景详情
     *
     * @param id 场景id
     * @return 场景详情
     */
    SysAiSceneDTO getDtoById(Long id);

    /**
     * 按场景键查询已启用的场景
     *
     * @param sceneKey 场景键
     * @return 场景实体，未启用或不存在时返回 null
     */
    SysAiSceneEntity getEnabledByKey(String sceneKey);

    /**
     * 新增场景
     *
     * @param dto 场景配置
     */
    void add(SysAiSceneDTO dto);

    /**
     * 更新场景
     *
     * @param dto 场景配置
     */
    void update(SysAiSceneDTO dto);

    /**
     * 删除场景
     *
     * @param ids 场景id列表
     */
    void delete(List<Long> ids);

    /**
     * 启用或停用场景
     *
     * @param id      场景id
     * @param enabled 是否启用
     */
    void setEnabled(Long id, Boolean enabled);

    /**
     * 查询场景的全部历史版本
     *
     * @param id 场景id
     * @return 版本列表（版本号倒序，current 标记场景当前版本）
     */
    List<AiSceneVersionListDTO> getVersionList(Long id);

    /**
     * 发布指定版本（切换发布指针并把快照写回场景配置）
     *
     * @param dto 场景id与目标版本号
     */
    void publish(AiSceneVersionOpDTO dto);

    /**
     * 回滚到指定版本（把历史快照写成新版本草稿，需再发布才生效）
     *
     * @param dto 场景id与目标版本号
     */
    void rollback(AiSceneVersionOpDTO dto);

    /**
     * 查询场景当前已发布版本的配置快照（生成任务启动时读取）
     *
     * @param sceneId 场景id
     * @return 已发布版本的配置快照，无发布版本时返回 null
     */
    AiSceneSnapshotDTO getPublishedSnapshot(Long sceneId);
}
