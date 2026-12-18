package com.openloom.core.service.dyapi;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.kernel.common.VersionListDTO;
import com.openloom.core.domain.dyapi.DyApiDebugDTO;
import com.openloom.core.domain.dyapi.DyApiDebugResult;
import com.openloom.core.domain.dyapi.DyApiField;
import com.openloom.core.domain.dyapi.DyApiQuery;
import com.openloom.core.domain.dyapi.DyApiTableMeta;
import com.openloom.core.domain.dyapi.DyApiValidateResultDTO;
import com.openloom.core.domain.dyapi.SysDyApiDTO;
import com.openloom.core.domain.dyapi.SysDynamicApiVersionDTO;
import org.noear.solon.core.handle.Context;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 动态API服务
 */
public interface IDynamicApiService {
    /**
     * 根据id查询动态API
     *
     * @param id 动态API的id
     * @return 动态API的dto
     */
    SysDyApiDTO getById(Long id);

    /**
     * 分页查询动态Api列表
     *
     * @param query 查询参数（页码、要筛选的内容、排序字段等等）
     * @return 动态Api列表
     */
    EasyPageResult<SysDyApiDTO> getPageList(DyApiQuery query);

    /**
     * 执行动态API
     *
     * @param ctx    请求上下文
     * @param prefix path固定的前缀
     * @return 动态API的返回结果
     */
    Object execute(Context ctx, String prefix);

    /**
     * 统一执行入口（HTTP 与 MCP 共用）：方法校验、访问控制、平台写保护与三类执行器
     *
     * @param dto        接口配置
     * @param httpMethod HTTP 请求方法；null=调用方无方法语义（MCP），跳过方法匹配
     * @param query      URL/表单参数（每键首值）
     * @param body       请求体原文
     * @param header     请求头（每键首值）
     * @param args       脚本额外参数（MCP 工具 arguments 原对象）；HTTP 调用为 null
     * @return 执行结果
     */
    Object invoke(SysDyApiDTO dto, String httpMethod, Map<String, String> query, String body,
                  Map<String, String> header, Map<String, Object> args);

    /**
     * MCP 调用执行入口：与 HTTP 入口同一执行链，身份由密钥归属账号建立；
     * 不校验接口配置的权限点（能调用哪些工具由密钥授权清单决定），
     * 平台写保护、租户注入、只读判定等约束不变
     *
     * @param dto    接口配置
     * @param query  URL/表单参数（每键首值）
     * @param body   请求体原文
     * @param header 请求头（每键首值）
     * @param args   工具 arguments 原对象
     * @return 执行结果
     */
    Object invokeForMcp(SysDyApiDTO dto, Map<String, String> query, String body,
                        Map<String, String> header, Map<String, Object> args);

    /**
     * 动态接口管理面来源断言：MCP 服务内建接口不允许通过动态接口端点管理
     *
     * @param dto 保存/发布请求（按 id 查库；新增按请求来源判定）
     */
    void assertHttpOrigin(SysDyApiDTO dto);

    /**
     * 按ID校验接口均非 MCP 来源（管理端点删除/发布/版本/状态变更前调用）
     *
     * @param ids 接口ID清单
     */
    void assertHttpOriginByIds(List<Long> ids);

    /**
     * 保存 MCP 服务内建接口（来源固定 MCP、自动发布）：仅 MCP 域调用，
     * 路径为空时自动生成，权限点/匿名/启用等按 MCP 语义强制
     *
     * @param dto 接口配置
     * @return 接口ID
     */
    Long saveMcpApi(SysDyApiDTO dto);

    /**
     * 按ID取 MCP 服务内建接口（工具编辑回显）：非 MCP 来源返回null
     *
     * @param apiId 接口ID
     * @return 接口配置
     */
    SysDyApiDTO getMcpApiById(Long apiId);

    /**
     * 清理无工具引用的 MCP 内建接口（逻辑删除，工具删除/改绑后调用）
     *
     * @param apiIds 候选接口ID
     */
    void deleteOrphanMcpApis(Collection<Long> apiIds);

    /**
     * 按ID取已发布接口（MCP 工具调用专用）：仅返回启用且已发布（version&gt;0）的接口，
     * 不做管理权限校验（调用者身份由工具调用链路建立，接口权限点由 DynamicApiService 统一校验）
     *
     * @param apiId 接口ID
     * @return 已发布接口配置，不存在/停用/未发布返回null
     */
    SysDyApiDTO getPublishedById(Long apiId);

    /**
     * 保存草稿（元数据即时保存，设计内容写入草稿列，不编译脚本、不做SQL试运行、不影响运行时）
     *
     * @param dto 动态API的dto
     * @return 接口ID（新增时返回新ID）
     */
    Long saveDraft(SysDyApiDTO dto);

    /**
     * 发布（完整校验后版本号+1并生效，清空草稿；已发布且设计内容未变化且无草稿时不新增版本）
     *
     * @param dto 动态API的dto（可携带当前编辑中的设计内容，未携带则取草稿/当前生效内容；metaOnly=true 时忽略设计字段，仅同步元数据）
     * @return true=已生成新版本（含首次发布）；false=已发布且内容未变化，仅同步了元数据
     */
    boolean publish(SysDyApiDTO dto);

    /**
     * 分页查询版本历史
     *
     * @param id       动态API的id
     * @param pageNum  页码
     * @param pageSize 每页条数
     * @return 版本列表（含当前生效版本与最新版本号）
     */
    VersionListDTO<SysDynamicApiVersionDTO> getVersions(Long id, Integer pageNum, Integer pageSize);

    /**
     * 恢复历史版本（仅切换生效指针，不新增版本行，草稿保留不动）
     *
     * @param id      动态API的id
     * @param version 要恢复的版本号
     */
    void restoreVersion(Long id, Integer version);

    /**
     * 删除非当前生效版本（逻辑删除，版本号不复用）
     *
     * @param id      动态API的id
     * @param version 要删除的版本号
     */
    void deleteVersion(Long id, Integer version);

    /**
     * 删除动态API
     *
     * @param ids 要删除的动态API的id列表
     */
    void delete(List<Long> ids);

    /**
     * 启用/禁用动态API
     *
     * @param ids    要启用的动态API的id列表
     * @param enable 是否启用
     */
    void changeStatus(List<Long> ids, Boolean enable);

    /**
     * 校验草稿配置（AI 生成场景使用：与保存草稿/发布同一套校验口径，只读、不落库、不清缓存、不加锁）
     *
     * @param dto 待校验的接口配置（元信息 + 设计内容）
     * @return 校验结果（是否通过、问题清单、表绑定类清洗后的启用字段清单）
     */
    DyApiValidateResultDTO validateDraft(SysDyApiDTO dto);

    /**
     * 调试执行动态API（草稿试运行：执行当前编辑内容而不落库；跳过权限与方法校验，异常转为结果返回）
     *
     * @param dto 调试请求（接口草稿 + 模拟请求参数）
     * @param ctx 调试请求上下文（脚本类的 request/context 变量取调试请求自身）
     * @return 调试结果（状态码/提示/服务端耗时/执行数据）
     */
    DyApiDebugResult debug(DyApiDebugDTO dto, Context ctx);

    /**
     * 推算动态API的响应字段（手写SQL类以示例参数真实试运行读结果集元数据，0 行也可得列结构；表绑定类按列元数据静态推算）
     *
     * @param dto 推算请求（接口草稿 + 示例请求参数）
     * @return 响应字段清单
     */
    List<DyApiField> inferFields(DyApiDebugDTO dto);

    /**
     * 读取指定数据源的表与视图清单（表绑定选表与手写SQL 智能提示用）
     *
     * @param dsName 数据源名称，可为空（空=默认数据源）
     * @return 表/视图元数据清单（按名称忽略大小写排序）
     */
    List<DyApiTableMeta> metaTables(String dsName);

    /**
     * 读取指定数据源中指定表的列清单（字段提示与租户列选择用）
     *
     * @param dsName 数据源名称，可为空（空=默认数据源）
     * @param table  物理表名
     * @return 列清单（列名/物理类型/语义类型/注释）
     */
    List<DyApiField> metaColumns(String dsName, String table);

    /**
     * 按接口路径读取启用字段清单（动态页面设计器组件自动绑定用）
     *
     * @param path 接口路径
     * @return 启用字段清单；接口未保存此类结构时为空列表
     */
    List<DyApiField> responseFields(String path);
}
