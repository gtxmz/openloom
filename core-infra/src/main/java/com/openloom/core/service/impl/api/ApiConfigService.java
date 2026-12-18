package com.openloom.core.service.impl.api;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.*;
import com.openloom.core.domain.api.*;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.domain.api.proxy.SysApiConfigEntityProxy;
import com.openloom.core.kernel.common.LabelValue;
import com.openloom.core.domain.log.SysReqLogEntity;
import com.openloom.core.script.OpenloomScripts;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.api.IApiConfigService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.DbUtils;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.core.service.impl.http.HttpSupport;
import com.openloom.common.utils.IdUtils;
import lombok.extern.slf4j.XSlf4j;
import okhttp3.HttpUrl;
import okhttp3.Request;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.noear.liquor.eval.CodeSpec;
import org.noear.liquor.eval.ParamSpec;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@XSlf4j
@Component
@Valid
public class ApiConfigService extends BaseService<SysApiConfigEntity, SysApiConfigEntityProxy> implements IApiConfigService, TableSyncProvider, ISeedImportService {
    @Inject
    protected ICacheService cacheService;

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysApiConfigEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        int inserted = (int) insertSeed(rows);
        afterTranCommit(() -> OpenloomCacheExecutor.remove(cacheService,
                CacheKey.API_CONFIG_ALL + "," + CacheKey.API_CONFIG_DTO_ALL, CacheKey.API_CONFIG_TAG));
        return inserted;
    }
    //处理请求的脚本的缓存，主键是接口编码，因为不同接口处理脚本相同的可能性极低；值携带脚本md5，命中时校验以感知其他节点更新
    private final Map<String, CachedCodeSpec> requestScriptCodeSpecCache = new ConcurrentHashMap<>();
    //结果分析器脚本的缓存，主键是脚本的md5，因为不同接口处理结果分析器脚本很可能是相同的
    private final Map<String, CodeSpec> resultAnalyzerCodeSpecCache = new ConcurrentHashMap<>();
    private final String businessName = "接口配置";

    /**
     * 请求脚本编译缓存条目：脚本md5用于命中时校验，感知其他节点上的脚本更新
     */
    record CachedCodeSpec(String md5, CodeSpec codeSpec) {
    }

    /**
     * 缓存命中校验：缓存条目的脚本md5与当前脚本一致才可复用编译结果（感知跨节点更新）
     */
    static boolean isCacheValid(CachedCodeSpec cached, String script) {
        return cached != null && Objects.equals(cached.md5(), HashUtils.md5(script));
    }

    public static final Class<?>[] SYNC_TABLES = {SysApiConfigEntity.class, SysApiClientEntity.class};

    @Inject
    protected EasyEntityQuery masterDb;
    @Inject("${" + ConfigKey.USE_MASTER_IN_LOG + "}")
    protected Boolean useMaster;
    /**
     * 日志数据源：请求日志表位于独立日志库（不与主库同库），与 LogService 口径一致
     */
    private EasyEntityQuery logDb;

    /**
     * 初始化日志数据源：默认写 log 数据源，配置 open-loom.log.useMasterInLog=true 时写主库
     */
    @Init
    public void initLogDb() {
        logDb = Boolean.TRUE.equals(useMaster) ? masterDb : DbUtils.getEasyEntityQueryNotNull("log");
    }

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }

    @Override
    @Cache(key = CacheKey.API_CONFIG + ":${code}", seconds = 3600, tags = CacheKey.API_CONFIG_TAG)
    @Nullable
    public SysApiConfigEntity getByCode(String code) {
        if (StringUtils.isEmpty(code)) {
            return null;
        }
        return query(apiConfig -> apiConfig.code().eq(code)).firstOrNull();
    }

    @Override
    @Nullable
    public CodeSpec getRequestScriptCodeSpec(String code) {
        //获取本类的代理类然后再调用getByCode，否则类内部调用getByCode方法的话缓存注解会失效
        var entity = BeanUtils.getBean(getClass()).getByCode(code);
        AssertUtils.notNull(entity, "接口编码[" + code + "]不存在");
        return resolveRequestScriptCodeSpec(code, entity.getScript());
    }

    /**
     * 解析请求脚本 CodeSpec：按脚本 md5 校验缓存，脚本变更或其它节点更新后重新编译
     *
     * @param code   接口编码
     * @param script 请求脚本内容
     * @return 代码声明（脚本为空时返回 null 并移除缓存）
     */
    @Nullable
    CodeSpec resolveRequestScriptCodeSpec(String code, String script) {
        var md5 = HashUtils.md5(script);
        var cached = requestScriptCodeSpecCache.get(code);
        if (isCacheValid(cached, script)) {
            return cached.codeSpec();
        }
        var codeSpec = getRequestCodeSpec(script);
        if (codeSpec != null) {
            if (script.contains("\n")) {
                OpenloomScripts.compile(codeSpec);
            } else {
                OpenloomScripts.compileExpression(codeSpec);
            }
            requestScriptCodeSpecCache.put(code, new CachedCodeSpec(md5, codeSpec));
        } else {
            requestScriptCodeSpecCache.remove(code);
        }
        return codeSpec;
    }

    @Override
    @Nullable
    public CodeSpec getResultAnalyzerCodeSpec(String code) {
        //获取本类的代理类然后再调用getByCode，否则类内部调用getByCode方法的话缓存会失效
        var entity = BeanUtils.getBean(getClass()).getByCode(code);
        AssertUtils.notNull(entity, "接口编码[" + code + "]不存在");
        var md5 = HashUtils.md5(entity.getResultAnalyzer());
        if (StringUtils.isEmpty(md5)) {
            return null;
        }
        if (resultAnalyzerCodeSpecCache.containsKey(md5)) {
            return resultAnalyzerCodeSpecCache.get(md5);
        } else {
            var codeSpec = getResponseCodeSpec(entity.getResultAnalyzer());
            if (codeSpec != null) {
                if (entity.getResultAnalyzer().contains("\n")) {
                    OpenloomScripts.compile(codeSpec);
                } else {
                    OpenloomScripts.compileExpression(codeSpec);
                }
                resultAnalyzerCodeSpecCache.put(md5, codeSpec);
            }
            return codeSpec;
        }
    }

    @Override
    @Cache(key = CacheKey.API_CONFIG + ":${id}", seconds = 3600, tags = CacheKey.API_CONFIG_TAG)
    @Nullable
    public SysApiConfigEntity getById(Long id) {
        if (id == null) {
            return null;
        }
        return queryById(id);
    }

    @Override
    @Cache(key = CacheKey.API_CONFIG_DTO_ALL, seconds = 3600, tags = CacheKey.API_CONFIG_TAG)
    public @NonNull List<SysApiConfigDTO> getList() {
        return queryList(SysApiConfigDTO.class);
    }

    @Override
    public @NonNull EasyPageResult<SysApiConfigDTO> getPageList(@Validated @NotNull(message = "请求参数不能为null") ApiConfigQuery query) {
        return query(apiConfig -> {
            apiConfig.code().like(query.getCode());
            apiConfig.name().like(query.getName());
            apiConfig.method().eq(query.getMethod());
            apiConfig.url().like(query.getUrl());
        }).orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(SysApiConfigDTO.class).toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    @CacheRemove(tags = CacheKey.API_CONFIG_TAG)
    @Lock(value = LockKey.API_CONFIG_EDIT, name = businessName)
    @Transaction
    public void update(@NotNull(message = "参数不能为null") @Validated SysApiConfigDTO dto) {
        if (dto.getId() == null) {
            throw new ArgumentException("id不能为空");
        }
        if (query(config -> {
            config.id().ne(dto.getId());
            config.code().eq(dto.getCode());
        }).any()) {
            throw new ArgumentException("接口编码[" + dto.getCode() + "]已存在");
        }
        var dbEntity = queryById(dto.getId());
        AssertUtils.notNull(dbEntity, "接口ID[" + dto.getId() + "]不存在");
        updatable(dto.toEntity()).setIgnoreColumns(apiConfig -> apiConfig.deletable()).executeRows();
        var requestScriptChanged = dto.getScript() == null ? dbEntity.getScript() != null : !dto.getScript().equals(dbEntity.getScript());
        if (requestScriptChanged) {
            var codeSpec = getRequestCodeSpec(dto.getScript());
            if (codeSpec != null) {
                try {
                    if (dto.getScript().contains("\n")) {
                        OpenloomScripts.compile(codeSpec);
                    } else {
                        OpenloomScripts.compileExpression(codeSpec);
                    }
                } catch (Exception e) {
                    log.error("请求脚本编译失败", e);
                    throw new ArgumentException("请求脚本编译失败：" + e.getMessage());
                }
            }
            // codeSpec为null时不能put（ConcurrentHashMap不允许null值），改为移除旧缓存
            if (codeSpec == null) {
                requestScriptCodeSpecCache.remove(dto.getCode());
            } else {
                requestScriptCodeSpecCache.put(dto.getCode(), new CachedCodeSpec(HashUtils.md5(dto.getScript()), codeSpec));
            }
        }
        var resultAnalyzerCode = dto.getResultAnalyzer();
        var resultAnalyzerChanged = resultAnalyzerCode == null ? dbEntity.getResultAnalyzer() != null :
                !resultAnalyzerCode.equals(dbEntity.getResultAnalyzer());
        var md5 = HashUtils.md5(resultAnalyzerCode);
        if (StringUtils.isNotEmpty(md5) && resultAnalyzerChanged) {
            var resultCodeSpec = getResponseCodeSpec(dto.getResultAnalyzer());
            try {
                if (dto.getResultAnalyzer().contains("\n")) {
                    OpenloomScripts.compile(resultCodeSpec);
                } else {
                    OpenloomScripts.compileExpression(resultCodeSpec);
                }
            } catch (Exception e) {
                log.error("返回结果分析器编译失败，接口编码[{}]", dto.getCode(), e);
                throw new ArgumentException("返回结果分析器编译失败：" + e.getMessage());
            }
            var oldMd5 = HashUtils.md5(dbEntity.getResultAnalyzer());
            if (StringUtils.isNotEmpty(oldMd5) && !oldMd5.equals(md5)) {
                resultAnalyzerCodeSpecCache.remove(oldMd5);
            }
            resultAnalyzerCodeSpecCache.put(md5, resultCodeSpec);
        }
        OpenloomScripts.discard("sys_api_config", dto.getId(), "script");
        OpenloomScripts.discard("sys_api_config", dto.getId(), "resultAnalyzer");
    }

    @Override
    @CacheRemove(tags = CacheKey.API_CONFIG_TAG)
    @Lock(value = LockKey.API_CONFIG_EDIT, name = businessName)
    @Transaction
    public void add(@NotNull(message = "参数不能为null") @Validated SysApiConfigDTO dto) {
        var entity = dto.toEntity();
        if (entity.getDeletable() == null) {
            entity.setDeletable(true);
        }
        if (query(config -> config.code().eq(entity.getCode())).any()) {
            throw new ArgumentException("接口编码[" + entity.getCode() + "]已存在");
        }
        insert(entity);
        var codeSpec = getRequestCodeSpec(dto.getScript());
        if (codeSpec != null) {
            try {
                OpenloomScripts.compile(codeSpec);
                requestScriptCodeSpecCache.put(dto.getCode(), new CachedCodeSpec(HashUtils.md5(dto.getScript()), codeSpec));
            } catch (Exception e) {
                log.error("接口编码[{}]的请求脚本编译失败", entity.getCode(), e);
                throw new ArgumentException("请求脚本编译失败:" + e.getMessage());
            }
        }
        var md5 = HashUtils.md5(dto.getResultAnalyzer());
        if (StringUtils.isNotEmpty(md5) && !resultAnalyzerCodeSpecCache.containsKey(md5)) {
            var resultCodeSpec = getResponseCodeSpec(dto.getResultAnalyzer());
            try {
                if (dto.getResultAnalyzer().contains("\n")) {
                    OpenloomScripts.compile(resultCodeSpec);
                } else {
                    OpenloomScripts.compileExpression(resultCodeSpec);
                }
            } catch (Exception e) {
                log.error("接口编码[{}]的响应分析器编译失败", entity.getCode());
                throw new ArgumentException("响应分析器编译失败" + e.getMessage());
            }
            resultAnalyzerCodeSpecCache.put(md5, resultCodeSpec);
        }
    }

    @Override
    @CacheRemove(tags = CacheKey.API_CONFIG_TAG)
    @Lock(value = LockKey.API_CONFIG_EDIT, name = businessName)
    @Transaction
    public void delete(List<Long> ids) {
        if (ListUtils.isEmpty(ids)) {
            return;
        }
        //查下要删除的id列表中有没有是不可删除的
        var list = query(apiConfig -> {
            apiConfig.id().in(ids);
            apiConfig.deletable().eq(false);
        }).selectColumn(apiConfig -> apiConfig.code()).toList();
        if (!list.isEmpty()) {
            //有不可删除的直接抛异常
            throw new ArgumentException("接口编码[" + String.join(",", list) + "]不可删除");
        }
        //前面list查的是不可删除的，现在要改成只查这些id对应的
        list = query(apiConfig -> apiConfig.id().in(ids)).selectColumn(apiConfig -> apiConfig.code()).toList();
        deleteByIds(ids);
        list.forEach(code -> requestScriptCodeSpecCache.remove(code));
        ids.forEach(id -> {
            OpenloomScripts.discard("sys_api_config", id, "script");
            OpenloomScripts.discard("sys_api_config", id, "resultAnalyzer");
        });
    }

    @Override
    public void saveLog(SysReqLogEntity logEntity) {
        if (logEntity != null) {
            if (logEntity.getCompId() == null) {
                logEntity.setCompId(AuthSupport.getCompId());
            }
            var dbLogEntity = logDb.queryable(SysReqLogEntity.class)
                    .configure(config -> config.setPrintSQL(false))
                    .whereById(logEntity.getId()).firstOrNull();
            if (dbLogEntity != null) {//更新
                if (logDb.updatable(logEntity).executeRows() == 0) {
                    log.error("接口编码：{}，更新API接口日志失败：{}", logEntity.getCode(), JsonUtils.serialize(logEntity));
                }
                var retryLog = dbLogEntity.toRetryLog();
                retryLog.setId(IdUtils.getId());
                logDb.insertable(retryLog)
                        .configure(config -> config.setPrintSQL(false))
                        .executeRows();//将之前的记录写入到重试表中
            } else {//新增
                if (logDb.insertable(logEntity).configure(config -> config.setPrintSQL(false)).executeRows() == 0) {
                    log.error("接口编码：{}，写入API接口日志失败：{}", logEntity.getCode(), JsonUtils.serialize(logEntity));
                }
            }
        }
    }

    @Override
    @Lock(value = LockKey.API_CLIENT_EDIT, name = businessName)
    public void addOrUpdateClient(@Validated @NotNull(message = "参数不能为null") SysApiClientDTO dto) {
        if (StringUtils.isNotEmpty(dto.getProxyServer())) {
            AssertUtils.notNull(dto.getProxyPort(), "代理服务器端口不能为空");
        }
        if (StringUtils.isNotEmpty(dto.getProxyPassword())) {
            AssertUtils.notEmpty(dto.getProxyUsername(), "代理服务器密码不为空时账号也不能为空");
        }
        if (dto.getId() == null) {
            AssertUtils.isFalse(db.queryable(SysApiClientEntity.class).where(apiClient -> apiClient.name().eq(dto.getName())).any()
                    , "客户端名称[" + dto.getName() + "]已存在");
            dto.setId(IdUtils.getId());
            db.insertable(dto.toEntity()).executeRows();
        } else {
            var dbEntity = db.queryable(SysApiClientEntity.class).whereById(dto.getId()).firstOrNull();
            AssertUtils.notNull(dbEntity, "客户端ID[" + dto.getId() + "]不存在");
            if (!dbEntity.getName().equals(dto.getName())) {
                AssertUtils.isFalse(db.queryable(SysApiClientEntity.class).where(apiClient -> apiClient.name().eq(dto.getName())).any()
                        , "客户端名称[" + dto.getName() + "]已存在");
            }
            db.updatable(dto.toEntity()).executeRows();
        }
    }

    @Override
    @Lock(value = LockKey.API_CLIENT_EDIT, name = businessName)
    public void deleteClient(@NotNull(message = "参数不能为null") List<Long> ids) {
        var list = query(apiConfig -> apiConfig.clientId().in(ids)).selectColumn(apiConfig -> apiConfig.code()).toList();
        var size = list.size();
        if (size > 5) {
            list = list.stream().limit(5).toList();
        }
        AssertUtils.isEmpty(list, "接口编码[" + String.join(",", list) + "]" + (size > 5 ? "等" + size + "个接口" : "") + "仍在引用要删除的客户端，请确认！");
        db.deletable(SysApiClientEntity.class).whereByIds(ids).allowDeleteStatement(true).executeRows();
    }

    @Override
    public List<LabelValue> getLabelValueList() {
        return queryList().stream().map(apiConfig -> new LabelValue(apiConfig.getCode() + "," + apiConfig.getName(), apiConfig.getId().toString())).toList();
    }

    @Override
    public List<SysApiClientDTO> getClientList() {
        var list = db.queryable(SysApiClientEntity.class).select(SysApiClientDTO.class).toList();
        list.forEach(dto -> dto.setProxyPassword(null));
        return list;
    }

    @Override
    public List<SimpleApiClientDTO> getSimpleClientList() {
        return db.queryable(SysApiClientEntity.class).select(SimpleApiClientDTO.class).toList();
    }

    /**
     * 根据脚本生成处理请求的代码声明
     *
     * @param script 脚本内容
     * @return 代码声明
     */
    public CodeSpec getRequestCodeSpec(String script) {
        if (StringUtils.isEmpty(script)) {
            return null;
        }
        return new CodeSpec(script)
                .parameters(new ParamSpec("requestBuilder", Request.Builder.class),
                        new ParamSpec("urlBuilder", HttpUrl.Builder.class),
                        new ParamSpec("apiConfig", SysApiConfigDTO.class),
                        new ParamSpec("body", HttpSupport.Body.class))
                .returnType(null);
    }

    /**
     * 根据脚本生成处理响应的代码声明，主要是判断请求是否成功
     *
     * @param script 脚本内容
     * @return 代码声明
     */
    public CodeSpec getResponseCodeSpec(String script) {
        if (StringUtils.isEmpty(script)) {
            return null;
        }
        return new CodeSpec(script)
                .parameters(new ParamSpec("result", String.class),
                        new ParamSpec("body", String.class))
                .returnType(Object.class);
    }
}
