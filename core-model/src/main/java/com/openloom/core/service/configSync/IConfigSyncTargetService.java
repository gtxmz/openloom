package com.openloom.core.service.configSync;

import com.openloom.core.domain.configSync.SyncApplyResult;
import com.openloom.core.domain.configSync.SyncAuthDTO;
import com.openloom.core.domain.configSync.SyncAuthResult;
import com.openloom.core.domain.configSync.SyncBootstrapDTO;
import com.openloom.core.domain.configSync.SyncBootstrapResult;
import com.openloom.core.domain.configSync.SyncImportDTO;
import com.openloom.core.domain.configSync.SyncInventoryQuery;
import com.openloom.core.domain.configSync.SyncInventoryResult;
import com.openloom.core.domain.configSync.SyncPackage;
import com.openloom.core.domain.configSync.SyncPreviewResult;
import com.openloom.core.domain.configSync.SyncStatusResult;
import com.openloom.core.domain.configSync.SyncOperator;

/**
 * 配置同步接收端服务（正式区侧）：凭据认证、整包预检与整包落库。
 * <p>
 * 该侧只接受「配置同步」这一个变更来源：认证通过后签发的同步令牌只用于随后的预检与执行，
 * 不创建登录会话，也不授予任何常规业务接口的访问能力。
 */
public interface IConfigSyncTargetService {

    /**
     * 校验超管凭据并签发短时同步令牌
     *
     * @param dto 超管账号、密码与动态码
     * @return 同步令牌与有效期
     */
    SyncAuthResult auth(SyncAuthDTO dto);

    /**
     * 校验同步令牌（预检与执行接口的请求头令牌）
     *
     * @param token 同步令牌
     * @return 令牌对应的正式区认证超管（同步记录留痕与审计字段归属用）
     */
    SyncOperator checkToken(String token);

    /**
     * 目标侧现状摘要：按源侧对象清单返回目标库现有对象的内容摘要，并给出「目标多出」清单。
     * <p>
     * 调用方必须传全量清单（源侧全部可同步对象），否则未列入的目标对象会被判为多出；
     * 本接口只读，不落库。
     *
     * @param query 源侧全量对象清单
     * @return 目标侧摘要
     */
    SyncInventoryResult inventory(SyncInventoryQuery query);

    /**
     * 整包预检：校验 ID 冲突、业务键冲突、字典存在性与字典编码唯一，不落库
     *
     * @param pkg 同步包
     * @return 逐行结论
     */
    SyncPreviewResult preview(SyncPackage pkg);

    /**
     * 整包执行：按依赖顺序原样落库
     * <p>落库按对象类型分块、每块按 500 行一批各自提交（不再是单事务）：
     * 每一批都以主键做幂等 upsert，失败后重新执行同一份包即可从断点续传；
     * 代价是中途失败时已提交的批次不回滚，配置以「按批推进」为准而不是整包原子。</p>
     *
     * @param pkg 同步包
     * @return 执行结果
     */
    SyncApplyResult apply(SyncPackage pkg);

    /**
     * 当前部署在配置同步中的角色状态（是否冻结、清零确认文案）
     *
     * @return 角色状态
     */
    SyncStatusResult status();

    /**
     * 初始化清零：清空正式区全部同步对象表，仅冻结态可执行。
     * <p>
     * 清零后正式区业务配置为空，只能由测试区同步写入；这是首次接管前的一次性前置动作，
     * 重复执行等价于再次清零（幂等）。
     *
     * @param dto 动态码与输入型确认文案
     * @return 逐表清零结果
     */
    SyncBootstrapResult bootstrap(SyncBootstrapDTO dto);

    /**
     * 上传离线包：把浏览器上传的文件托管为同步包文件（系统页无文件上下文，不走通用上传接口）
     *
     * @param content 文件内容
     * @return 托管文件 ID（预检与执行据此读取）
     */
    Long uploadImportPackage(byte[] content);

    /**
     * 离线包预检：读入托管文件并按在线同步同一套规则做 dry-run，不落库
     *
     * @param dto 包文件 ID
     * @return 逐行结论
     */
    SyncPreviewResult importPreview(SyncImportDTO dto);

    /**
     * 离线包执行：读入托管文件并整包落库，需当前超管动态码二次确认
     *
     * @param dto 包文件 ID 与动态码
     * @return 执行结果
     */
    SyncApplyResult importApply(SyncImportDTO dto);
}
