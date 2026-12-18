package com.openloom.core.service.impl.dict;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.domain.dict.DictItemLookup;
import com.openloom.core.domain.dict.SysDictDTO;
import com.openloom.core.domain.dict.SysDictEntity;
import com.openloom.core.domain.dict.SysDictItemDTO;
import com.openloom.core.domain.dict.SysDictItemEntity;
import com.openloom.core.domain.dict.proxy.SysDictEntityProxy;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.dict.IDictService;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotBlank;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;

@Valid
@Component
public class DictService extends BaseService<SysDictEntity, SysDictEntityProxy> implements IDictService, DictItemLookup, TableSyncProvider, ISeedImportService {
    @Inject
    protected IDictService self;
    @Inject
    protected ICacheService cacheService;

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysDictEntity.class, SysDictItemEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        int inserted = (int) SeedImportSupport.insertBatch(db, rows);
        var tag = entityType == SysDictEntity.class ? CacheKey.DICT_TAG : CacheKey.DICT_ITEM_TAG;
        afterTranCommit(() -> OpenloomCacheExecutor.remove(cacheService, null, tag));
        return inserted;
    }

    //字典已纳入配置同步清单：正式区冻结（open-loom.config.freeze=true）时，本类全部写方法的调用
    //都会在 easy-query 执行器层被 ConfigFreezeGuard 拦下，无需在此重复判定

    @Override
    @CacheRemove(tags = CacheKey.DICT_TAG)
    @Lock(value = LockKey.DICE_EDIT, name = "数据字典")
    public void addOrUpdate(@Validated @NotNull(message = "参数不能为空") SysDictDTO dto) {
        assertCodeKeySpaceSafe(dto.getCode());
        if (dto.getId() == null) {//新增
            //确保code没有重复
            AssertUtils.isFalse(query(dict -> dict.code().eq(dto.getCode())).any(), "编码[" + dto.getCode() + "]已存在");
            var entity = dto.toEntity();
            //系统内置标记只能由种子文件导入，业务新增一律为非系统字典
            entity.setSystem(false);
            insert(entity);
        } else {//更新
            var dbEntity = queryById(dto.getId());
            AssertUtils.notNull(dbEntity, "ID[" + dto.getId() + "]不存在");
            if (Boolean.TRUE.equals(dbEntity.getSystem())) {
                assertSystemDictChangeable(dbEntity, dto);
            }
            if (!dbEntity.getCode().equals(dto.getCode())) {//更改了编码，则检查更改后的编码是否已存在
                AssertUtils.isFalse(query(dict -> {
                    dict.code().eq(dto.getCode());
                    dict.id().ne(dto.getId());
                }).any(), "编码[" + dto.getCode() + "]已存在");
            }
            if (!dto.getEnable() && dbEntity.getEnable()) {
                assertNoReference(dto.getId());
            }
            update(dto.toEntity());
        }
    }

    /**
     * 字典编码与缓存键空间兼容性校验。
     * <p>字典按主键、按编码、全量列表三类缓存各自使用独立前缀，但纯数字编码与主键在业务语义上
     * 极易被调用方混用（前端把 code 当 id 传、脚本按 id 取 code），且历史上曾与主键共用缓存键；
     * 因此禁止纯数字编码与字面量 "all"（后者历史上是全量列表缓存的键片段），从数据源头消除歧义。</p>
     *
     * @param code 字典编码
     */
    private void assertCodeKeySpaceSafe(String code) {
        if (code == null) {
            return;
        }
        var trimmed = code.trim();
        AssertUtils.isFalse("all".equalsIgnoreCase(trimmed), "字典编码不允许使用保留字[all]");
        AssertUtils.isFalse(!trimmed.isEmpty() && trimmed.chars().allMatch(Character::isDigit),
                "字典编码[" + trimmed + "]不能是纯数字，避免与字典主键混淆");
    }

    /**
     * 系统内置字典的变更范围校验：仅允许修改名称、排序，编码/树形/启用状态均不可变更
     *
     * @param dbEntity 库中的字典
     * @param dto      提交的字典
     */
    private void assertSystemDictChangeable(SysDictEntity dbEntity, SysDictDTO dto) {
        AssertUtils.isTrue(Objects.equals(dbEntity.getCode(), dto.getCode()), "系统内置字典不允许修改编码");
        AssertUtils.isTrue(Objects.equals(dbEntity.getTree(), dto.getTree())
                        && Objects.equals(dbEntity.getEnable(), dto.getEnable()),
                "系统内置字典仅允许修改名称和排序");
    }

    @Override
    @CacheRemove(tags = CacheKey.DICT_TAG)
    @Transaction
    public void delete(@NotNull(message = "id不能为null") Long id) {
        var dict = queryById(id);
        AssertUtils.notNull(dict, "ID[" + id + "]不存在");
        AssertUtils.isFalse(Boolean.TRUE.equals(dict.getSystem()), "系统内置字典不允许删除");
        assertNoReference(dict);
        deleteById(id);
        //删除明细
        db.deletable(SysDictItemEntity.class)
                .where(di -> di.dictId().eq(id))
                .executeRows();
    }

    @Override
    @Cache(key = CacheKey.DICT_BY_ID + "${id}", seconds = 3600, tags = CacheKey.DICT_TAG)
    @Nullable
    public SysDictDTO getById(@NotNull(message = "id不能为null") Long id) {
        return queryById(id, SysDictDTO.class);
    }

    @Override
    @Cache(key = CacheKey.DICT_BY_CODE + "${code}", seconds = 3600, tags = CacheKey.DICT_TAG)
    @Nullable
    public SysDictDTO getByCode(@NotBlank(message = "编码不能为空") String code) {
        return query(dict -> dict.code().eq(code)).select(SysDictDTO.class).firstOrNull();
    }

    @Override
    @Cache(key = CacheKey.DICT_ALL, seconds = 3600, tags = CacheKey.DICT_TAG)
    @NonNull
    public List<SysDictDTO> getAll() {
        return query().orderBy(dict -> dict.sort().asc()).select(SysDictDTO.class).toList();
    }

    @Override
    @NonNull
    public List<SysDictDTO> getList(@NotNull(message = "参数不能为空") SysDictDTO dto) {
        return query().whereObject(dto).orderBy(dict -> dict.sort().asc()).select(SysDictDTO.class).toList();
    }

    @Override
    @CacheRemove(tags = CacheKey.DICT_ITEM_TAG)
    @Lock(value = LockKey.DICE_EDIT, name = "数据字典")
    public void addOrUpdateItem(@Validated @NotNull(message = "参数不能为空") SysDictItemDTO dto) {
        if (dto.getId() == null) {//新增
            AssertUtils.isFalse(db.queryable(SysDictItemEntity.class)
                    .where(di -> {
                        di.dictId().eq(dto.getDictId());
                        di.or(() -> {
                            di.name().eq(dto.getName());
                            di.value().eq(dto.getValue());
                        });
                    }).any(), "名称[" + dto.getName() + "]或值[" + dto.getValue() + "]已存在");
            db.insertable(dto.toEntity()).executeRows();
        } else {
            var dbEntity = db.queryable(SysDictItemEntity.class).whereById(dto.getId()).firstOrNull();
            AssertUtils.notNull(dbEntity, "ID[" + dto.getId() + "]不存在");
            assertSystemDictItemChangeable(dbEntity, dto);
            AssertUtils.isFalse(db.queryable(SysDictItemEntity.class)
                    .where(di -> {
                        di.dictId().eq(dto.getDictId());
                        di.id().ne(dto.getId());
                        di.or(() -> {
                            di.name().eq(dto.getName());
                            di.value().eq(dto.getValue());
                        });
                    }).any(), "名称[" + dto.getName() + "]或值[" + dto.getValue() + "]已存在");
            db.updatable(dto.toEntity()).executeRows();
        }
    }

    /**
     * 系统内置字典的字典项变更范围校验：按库中字典项所属字典判定（防止借修改 dictId 搬移字典项），
     * 仅允许修改名称、排序、启用状态，所属字典/值/父级均不可变更
     *
     * @param dbEntity 库中的字典项
     * @param dto      提交的字典项
     */
    private void assertSystemDictItemChangeable(SysDictItemEntity dbEntity, SysDictItemDTO dto) {
        var dict = queryById(dbEntity.getDictId());
        if (dict == null || !Boolean.TRUE.equals(dict.getSystem())) {
            return;
        }
        AssertUtils.isTrue(Objects.equals(dbEntity.getDictId(), dto.getDictId()),
                "系统内置字典的字典项不允许调整所属字典");
        AssertUtils.isTrue(Objects.equals(dbEntity.getValue(), dto.getValue())
                        && Objects.equals(dbEntity.getParentId(), dto.getParentId()),
                "系统内置字典的字典项仅允许修改名称、排序、启用状态");
    }

    @Override
    @CacheRemove(tags = CacheKey.DICT_ITEM_TAG)
    @Lock(value = LockKey.DICE_EDIT, name = "数据字典")
    public void deleteItem(@NotNull(message = "id不能为null") Long itemId) {
        var item = db.queryable(SysDictItemEntity.class).whereById(itemId).firstOrNull();
        if (item != null) {
            var dict = queryById(item.getDictId());
            AssertUtils.isFalse(dict != null && Boolean.TRUE.equals(dict.getSystem()),
                    "系统内置字典的字典项不允许删除");
        }
        db.deletable(SysDictItemEntity.class).whereById(itemId).executeRows();
    }

    @Override
    @Cache(key = CacheKey.DICT_ITEM + "${itemId}", seconds = 3600, tags = CacheKey.DICT_ITEM_TAG)
    public @Nullable SysDictItemDTO getItemById(@NotNull(message = "id不能为null") Long itemId) {
        return db.queryable(SysDictItemEntity.class).whereById(itemId).select(SysDictItemDTO.class).firstOrNull();
    }

    @Override
    @Cache(key = CacheKey.DICT_ITEM + "list_id:${dictId}", seconds = 3600, tags = CacheKey.DICT_ITEM_TAG)
    public @NonNull List<SysDictItemDTO> getItemList(@NotNull(message = "id不能为null") Long dictId) {
        return db.queryable(SysDictItemEntity.class)
                .where(di -> di.dictId().eq(dictId))
                .orderBy(di -> di.sort().asc())
                .select(SysDictItemDTO.class)
                .toList();
    }

    @Override
    @Cache(key = CacheKey.DICT_ITEM + "list_code:${code}", seconds = 3600, tags = CacheKey.DICT_ITEM_TAG)
    public @NonNull List<SysDictItemDTO> getItemList(@NotBlank(message = "编码不能为空") String code) {
        var dto = self.getByCode(code);
        AssertUtils.notNull(dto, "编码[" + code + "]不存在");
        return self.getItemList(dto.getId());
    }

    /**
     * 检查引用情况，如有引用则抛出异常
     * <p>引用来源=业务模型字段配置（sys_biz_data_model_field.dict_id，字段类型CODE时挂接该字典）；
     * 字典被引用后停用/删除会让相关字段取不到字典项，故在停用与删除两个写路径入口统一拦截</p>
     *
     * @param id 数据字典的ID
     */
    protected void assertNoReference(Long id) {
        var dict = queryById(id);
        AssertUtils.notNull(dict, "ID[" + id + "]不存在");
        assertNoReference(dict);
    }

    /**
     * 检查引用情况（字典实体已知时的重载，避免重复查询）
     *
     * @param dict 数据字典
     */
    protected void assertNoReference(SysDictEntity dict) {
        AssertUtils.isFalse(db.queryable(SysBizDataModelFieldEntity.class)
                        .where(field -> field.dictId().eq(dict.getId())).any(),
                "数据字典[" + dict.getName() + "]已被业务模型字段引用，请先调整相关字段配置后再停用或删除");
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysDictEntity.class, SysDictItemEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
