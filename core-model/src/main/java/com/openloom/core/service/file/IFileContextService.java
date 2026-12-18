package com.openloom.core.service.file;

import com.openloom.core.domain.file.FileContext;
import com.openloom.core.domain.file.FileContextType;
import org.noear.solon.core.handle.Context;

/**
 * 文件业务上下文服务：解析请求中的上下文、校验访问权限、维护文件与业务上下文的映射关系
 */
public interface IFileContextService {

    /**
     * 从请求头/查询参数/分享上下文中解析文件上下文
     *
     * @param ctx Solon请求上下文
     * @return 文件上下文
     */
    FileContext resolve(Context ctx);

    /**
     * 校验当前用户是否有权访问该上下文（不上传具体文件）
     *
     * @param ctx 文件上下文
     */
    void checkContextAccess(FileContext ctx);

    /**
     * 校验指定文件是否属于给定上下文
     *
     * @param fileId 文件ID
     * @param ctx    请求上下文
     */
    void checkFileAccess(Long fileId, FileContext ctx);

    /**
     * 校验文件读取权限（预览/下载/文件名查询专用）。
     * <p>先按上下文精确匹配；未匹配时，若当前用户拥有该文件所属业务的列表查询权限
     * （biz:data:{businessId}:page）则放行，与业务列表可查看全部数据字段的口径一致。
     * 写操作（上传/删除）不得使用本方法。</p>
     *
     * @param fileId 文件ID
     * @param ctx    请求上下文
     */
    void checkFileReadAccess(Long fileId, FileContext ctx);

    /**
     * 为文件保存业务上下文映射
     *
     * @param fileId 文件ID
     * @param ctx    文件上下文
     */
    void saveContext(Long fileId, FileContext ctx);

    /**
     * 仅解除文件与调用方声明上下文的绑定：只删除与 contextType/contextId/modelId 匹配的那一条登记。
     * <p>同一个 fileId 可能被多条业务数据、流程实例、动态页面引用（存量共享附件），
     * 通用删除接口必须只解绑当前上下文，不能抹掉其他引用。</p>
     *
     * @param fileId 文件ID
     * @param ctx    调用方声明并经授权的文件上下文
     * @return 解绑后该文件剩余的上下文登记数（0 表示已无任何引用）
     */
    int unbindContext(Long fileId, FileContext ctx);

    /**
     * 删除文件的全部上下文映射（仅在文件本体确定删除时调用，如清理任务判定无任何引用）
     *
     * @param fileId 文件ID
     */
    void deleteContext(Long fileId);

    /**
     * 将源上下文的文件映射迁移到目标上下文
     *
     * @param fromType 源上下文类型
     * @param fromId   源上下文ID
     * @param toCtx    目标上下文
     */
    void migrateContext(FileContextType fromType, Long fromId, FileContext toCtx);
}
