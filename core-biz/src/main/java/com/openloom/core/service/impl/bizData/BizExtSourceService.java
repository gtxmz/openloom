package com.openloom.core.service.impl.bizData;

import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.domain.bizDesign.BizDesignFieldConstants;
import com.openloom.core.domain.bizDesign.SysBizDataModelEntity;
import com.openloom.core.domain.bizQuery.BizExtSourceDTO;
import com.openloom.core.domain.bizQuery.SysBizExtSourceEntity;
import com.openloom.core.domain.bizQuery.proxy.SysBizExtSourceEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.bizData.IBizExtSourceService;
import com.openloom.core.service.dydatasource.IDynamicDataSourceService;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.Valid;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 外部只读数据源模型配置服务实现。
 *
 * <p>保存即校验：模型必须存在且可承载外部源、数据源必须已启用、对象类型/对象名/租户隔离列必须可安全拼入 SQL。
 * 读取按模型ID缓存，任何写操作按 tag 整体失效，避免多实例下缓存漂移。</p>
 */
@Component
@Valid
@Slf4j
public class BizExtSourceService extends BaseService<SysBizExtSourceEntity, SysBizExtSourceEntityProxy>
        implements IBizExtSourceService {
    /**
     * 外部对象类型：物理表
     */
    private static final String OBJECT_TYPE_TABLE = "TABLE";
    /**
     * 外部对象类型：视图
     */
    private static final String OBJECT_TYPE_VIEW = "VIEW";
    /**
     * 允许的外部对象类型
     */
    private static final Set<String> OBJECT_TYPES = Set.of(OBJECT_TYPE_TABLE, OBJECT_TYPE_VIEW);
    /**
     * SQL 标识符白名单：表名/视图名/列名拼入 SQL 前必须命中（首字符字母，最长64）
     */
    private static final Pattern IDENTIFIER_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_$]{0,63}$");

    @Inject
    private IDynamicDataSourceService dynamicDataSourceService;

    /**
     * 按模型ID读取外部源配置（缓存；外部源增删改时按 tag 整体失效）
     *
     * @param modelId 数据模型ID
     * @return 配置；模型未配置外部源时返回 null
     */
    @Override
    @Cache(key = CacheKey.BIZ_EXT_SOURCE_MODEL + "${modelId}", seconds = 3600, tags = CacheKey.BIZ_EXT_SOURCE_TAG)
    public BizExtSourceDTO getByModelId(Long modelId) {
        AssertUtils.notNull(modelId, "数据模型ID不能为空");
        var entity = query(source -> source.modelId().eq(modelId)).firstOrNull();
        return entity == null ? null : toDto(entity);
    }

    /**
     * 保存外部源配置：按模型ID upsert，readOnly 恒为 true；写前校验模型、数据源与对象名的合法性
     *
     * @param dto 配置
     * @return 保存后的配置（含配置ID）
     * @throws ArgumentException 校验不通过时抛出
     */
    @Override
    @Transaction
    @CacheRemove(tags = CacheKey.BIZ_EXT_SOURCE_TAG)
    @Lock(value = LockKey.BIZ_EXT_SOURCE_EDIT, name = "外部只读模型数据源")
    public BizExtSourceDTO save(BizExtSourceDTO dto) {
        AssertUtils.notNull(dto, "参数不能为空");
        validateShape(dto);
        var model = db.queryable(SysBizDataModelEntity.class).whereById(dto.getModelId()).firstOrNull();
        AssertUtils.notNull(model, "数据模型ID[" + dto.getModelId() + "]不存在");
        AssertUtils.isFalse(BizDesignFieldConstants.SOURCE_TYPE_DB_VIEW.equals(model.getSourceType()),
                "数据库视图模型不支持外部只读数据源");
        AssertUtils.isFalse(BizDesignFieldConstants.MODEL_TYPE_SUB.equals(model.getModelType()),
                "外部只读模型不支持子表");
        //数据源必须存在且已启用：配置期拦下，避免运行期取数才暴露连接不可用
        dynamicDataSourceService.getEnabledById(dto.getDatasourceId());
        var existing = query(source -> source.modelId().eq(dto.getModelId())).firstOrNull();
        if (existing != null) {
            AssertUtils.isTrue(dto.getId() == null || dto.getId().equals(existing.getId()),
                    "模型ID[" + dto.getModelId() + "]已存在外部数据源配置，不能跨模型修改");
        } else {
            AssertUtils.isNull(dto.getId(), "外部数据源配置ID[" + dto.getId() + "]不存在");
        }
        var entity = toEntity(dto);
        if (existing == null) {
            entity.setId(IdUtils.getId());
            insert(entity);
        } else {
            entity.setId(existing.getId());
            update(entity);
        }
        return toDto(entity);
    }

    /**
     * 按模型ID删除外部源配置（幂等；模型删除时一并清理）
     *
     * @param modelId 数据模型ID
     */
    @Override
    @Transaction
    @CacheRemove(tags = CacheKey.BIZ_EXT_SOURCE_TAG)
    @Lock(value = LockKey.BIZ_EXT_SOURCE_EDIT, name = "外部只读模型数据源")
    public void deleteByModelId(Long modelId) {
        AssertUtils.notNull(modelId, "数据模型ID不能为空");
        var entity = query(source -> source.modelId().eq(modelId)).firstOrNull();
        if (entity != null) {
            deleteById(entity.getId());
        }
    }

    /**
     * 入参形状校验（不触库，供保存与纯单元测试共用）：模型/数据源ID非空、对象类型 TABLE/VIEW、
     * 对象名与租户隔离列命中标识符白名单、paramJson 为空或合法 JSON 对象；校验后就地归一（去空白、类型大写）
     *
     * @param dto 配置
     * @throws ArgumentException 校验不通过时抛出
     */
    static void validateShape(BizExtSourceDTO dto) {
        AssertUtils.notNull(dto, "参数不能为空");
        AssertUtils.notNull(dto.getModelId(), "数据模型ID不能为空");
        AssertUtils.notNull(dto.getDatasourceId(), "数据源ID不能为空");
        var objectType = dto.getObjectType() == null ? "" : dto.getObjectType().trim().toUpperCase(Locale.ROOT);
        AssertUtils.isTrue(OBJECT_TYPES.contains(objectType), "对象类型只支持 TABLE 或 VIEW");
        dto.setObjectType(objectType);
        AssertUtils.notEmpty(dto.getObjectName(), "外部表/视图名不能为空");
        var objectName = dto.getObjectName().trim();
        AssertUtils.isTrue(IDENTIFIER_PATTERN.matcher(objectName).matches(),
                "外部表/视图名[" + objectName + "]不合法：需字母开头，仅含字母/数字/下划线/$，最长64，不含 schema 前缀");
        dto.setObjectName(objectName);
        if (StringUtils.isNotEmpty(dto.getTenantColumn())) {
            var tenantColumn = dto.getTenantColumn().trim();
            AssertUtils.isTrue(IDENTIFIER_PATTERN.matcher(tenantColumn).matches(),
                    "租户隔离列[" + tenantColumn + "]不合法：需字母开头，仅含字母/数字/下划线/$，最长64");
            dto.setTenantColumn(tenantColumn);
        } else {
            dto.setTenantColumn(null);
        }
        if (StringUtils.isNotEmpty(dto.getParamJson())) {
            try {
                var parsed = JsonUtils.deserialize(dto.getParamJson(), Map.class);
                AssertUtils.notNull(parsed, "附加参数JSON必须为JSON对象");
            } catch (ArgumentException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new ArgumentException("附加参数JSON格式非法：" + e.getMessage());
            }
        } else {
            dto.setParamJson(null);
        }
        //外部源恒只读：请求值不信任
        dto.setReadOnly(true);
    }

    /**
     * 实体转 DTO
     *
     * @param entity 实体
     * @return DTO
     */
    private static BizExtSourceDTO toDto(SysBizExtSourceEntity entity) {
        return BeanUtils.copyProperties(entity, BizExtSourceDTO.class);
    }

    /**
     * DTO 转实体（readOnly 强制 true，不信任请求值）
     *
     * @param dto 配置
     * @return 实体
     */
    private static SysBizExtSourceEntity toEntity(BizExtSourceDTO dto) {
        var entity = dto.toEntity();
        entity.setReadOnly(true);
        return entity;
    }
}
