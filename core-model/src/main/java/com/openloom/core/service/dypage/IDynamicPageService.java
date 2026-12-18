package com.openloom.core.service.dypage;

import com.openloom.core.domain.dypage.DynamicPageQuery;
import com.openloom.core.domain.dypage.ShareGrants;
import com.openloom.core.domain.dypage.SysDynamicPageDTO;
import com.openloom.core.domain.dypage.SysDynamicPageVersionDTO;
import com.openloom.core.kernel.common.VersionListDTO;
import org.jspecify.annotations.NonNull;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Validated;

import java.util.List;

public interface IDynamicPageService {
    void addOrUpdate(@Validated SysDynamicPageDTO pageDTO);

    /**
     * 保存页面草稿（只写草稿与元数据，不影响当前生效内容）
     *
     * @param pageDTO 页面配置
     * @return 页面ID
     */
    Long saveDraft(@Validated SysDynamicPageDTO pageDTO);

    /**
     * 发布页面（版本号+1并生效，清空草稿）
     *
     * @param pageDTO 页面配置（携带当前画布schema与元数据）
     * @return true=已生成新版本（含首次发布）；false=已发布且内容未变化，仅同步了元数据
     */
    boolean publish(@Validated SysDynamicPageDTO pageDTO);

    /**
     * 分页获取页面版本列表
     *
     * @param id       页面ID
     * @param pageNum  页码
     * @param pageSize 每页条数
     * @return 版本列表
     */
    VersionListDTO<SysDynamicPageVersionDTO> getVersions(@NotNull(message = "id不能为空") Long id,
                                                         @NotNull(message = "页码不能为空") Integer pageNum,
                                                         @NotNull(message = "每页条数不能为空") Integer pageSize);

    /**
     * 恢复历史版本（切换生效指针，不新增版本；草稿保留）
     *
     * @param id      页面ID
     * @param version 目标版本号
     */
    void restoreVersion(@NotNull(message = "id不能为空") Long id, @NotNull(message = "版本号不能为空") Integer version);

    /**
     * 删除非当前生效版本
     *
     * @param id      页面ID
     * @param version 目标版本号
     */
    void deleteVersion(@NotNull(message = "id不能为空") Long id, @NotNull(message = "版本号不能为空") Integer version);

    void setEnable(@NotNull(message = "id不能为空") Long id, @NotNull(message = "是否启用不能为空") Boolean enable);

    void setShare(Long id, Boolean shareable, Boolean shareLoginRequired);

    void delete(@NotNull(message = "id不能为空") Long id);

    @NonNull
    SysDynamicPageDTO getById(@NotNull(message = "id不能为空") Long id);

    /**
     * 根据pageId查询动态页面的schema，有缓存，会检查该用户是否有相应的菜单权限
     *
     * @param pageId    动态页面ID
     * @param checkPerm 是否校验权限（用户的权限菜单中有这个动态页面或者这个动态页面配置了可免登录访问）
     * @return 动态页面配置
     */
    String getSchema(@NotNull(message = "id不能为空") Long pageId, boolean checkPerm);

    /**
     * 根据pageId查询动态页面的schema，有缓存，不校验是否具有菜单权限
     *
     * @param pageId 动态页面ID
     * @return 动态页面配置
     */
    String getSchema(@NotNull(message = "id不能为空") Long pageId);

    /**
     * 按pageId读取动态页面配置（分享入口专用，不做登录校验，有缓存）：页面不存在或已停用时抛607
     *
     * @param pageId 动态页面ID
     * @return 动态页面配置
     */
    @NonNull
    SysDynamicPageDTO getSharePage(@NotNull(message = "id不能为空") Long pageId);

    /**
     * 根据pageId查询动态页面的schema（分享入口专用）：强制校验页面已开启分享，永不回落到菜单授权分支
     *
     * @param pageId 动态页面ID
     * @return 动态页面配置
     */
    String getShareSchema(@NotNull(message = "id不能为空") Long pageId);

    /**
     * 解析动态页面schema得到分享页数据访问声明集（业务/模型/字典），有缓存，供匿名分享访问时限定数据范围
     *
     * @param pageId 动态页面ID
     * @return 分享声明集
     */
    ShareGrants getShareGrants(@NotNull(message = "id不能为空") Long pageId);

    List<SysDynamicPageDTO> getTree(DynamicPageQuery query);
}
