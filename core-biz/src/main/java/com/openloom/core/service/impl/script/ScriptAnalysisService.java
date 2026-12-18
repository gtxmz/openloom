package com.openloom.core.service.impl.script;

import com.openloom.core.script.dto.ScriptAnalyzeDTO;
import com.openloom.core.script.dto.ScriptAnalyzeResultDTO;
import com.openloom.core.script.analysis.ScriptAnalysisProfile;
import com.openloom.core.script.analysis.ScriptAnalysisProfiles;
import com.openloom.core.script.analysis.ScriptAnalyzer;
import com.openloom.core.service.impl.bizDesign.BizScriptExecutor;
import com.openloom.core.service.script.IScriptAnalysisService;
import lombok.extern.slf4j.Slf4j;
import org.noear.liquor.eval.CodeSpec;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 脚本静态分析服务实现：场景登记、并发限流、超时降级与诊断缓存。
 * <p>分析不触碰业务数据，登录态即可调用；单次分析超时或并发占满时返回空诊断，
 * 前端保留本地补全与编辑器原有体验，不阻塞编辑。</p>
 */
@Component
@Slf4j
public class ScriptAnalysisService implements IScriptAnalysisService {
    /**
     * 脚本内容长度上限（字符），超限直接降级，避免大文本拖垮分析线程
     */
    private static final int MAX_CONTENT_LENGTH = 64 * 1024;
    /**
     * 单次分析硬超时（毫秒）
     */
    private static final long ANALYZE_TIMEOUT_MS = 1500L;
    /**
     * 获取分析许可的最长等待（毫秒），占满即快速降级
     */
    private static final long ACQUIRE_TIMEOUT_MS = 300L;
    /**
     * 诊断缓存容量
     */
    private static final int CACHE_LIMIT = 200;
    /**
     * 补全缓存有效期（毫秒）：同一位置反复触发时直接命中，内容或光标变化即失效
     */
    private static final long COMPLETION_CACHE_TTL_MS = 30_000L;
    /**
     * 补全缓存容量
     */
    private static final int COMPLETION_CACHE_LIMIT = 200;
    /**
     * 分析并发许可：按 CPU 核数，避免多人同时编辑打满分析线程
     */
    private final Semaphore permits = new Semaphore(Math.max(2, Runtime.getRuntime().availableProcessors()));
    /**
     * 诊断缓存：仅缓存不带补全的结果，按场景与内容摘要索引（LRU）
     */
    private final Map<String, ScriptAnalyzeResultDTO> diagnosticCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ScriptAnalyzeResultDTO> eldest) {
                    return size() > CACHE_LIMIT;
                }
            });
    /**
     * 补全缓存：按场景、内容摘要与光标位置索引，短 TTL 内同一位置反复触发直接命中（LRU）
     */
    private final Map<String, CachedResult> completionCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedResult> eldest) {
                    return size() > COMPLETION_CACHE_LIMIT;
                }
            });

    /**
     * 启动时登记分析场景：直接复用现有 CodeSpec 构建方法，保证声明集单一事实源
     */
    @Init
    public void init() {
        ScriptAnalysisProfiles.register(ScriptAnalysisProfiles.BIZ, BizScriptExecutor::buildScriptCodeSpec);
        warmUp();
    }

    /**
     * 异步预热分析器：提前完成 javac 与类路径枚举器的首次加载，降低首个补全请求的等待；
     * 预热失败不影响启动与后续分析
     */
    private void warmUp() {
        com.openloom.common.utils.ThreadUtils.run(() -> {
            try {
                ScriptAnalyzer.analyze(BizScriptExecutor.buildScriptCodeSpec(""), null, null, false);
            } catch (Throwable e) {
                log.debug("脚本静态分析预热失败: {}", e.getMessage());
            }
        });
    }

    /**
     * 分析脚本片段
     *
     * @param dto 分析请求
     * @return 分析结果
     */
    @Override
    public ScriptAnalyzeResultDTO analyze(ScriptAnalyzeDTO dto) {
        long start = System.currentTimeMillis();
        ScriptAnalyzeResultDTO result = new ScriptAnalyzeResultDTO();
        if (!ScriptAnalyzer.isSupported()) {
            return degrade("UNSUPPORTED", start);
        }
        String content = dto.getContent() == null ? "" : dto.getContent();
        if (content.length() > MAX_CONTENT_LENGTH) {
            return degrade("TOO_LARGE", start);
        }
        ScriptAnalysisProfile profile = ScriptAnalysisProfiles.get(dto.getScene());
        if (profile == null) {
            return degrade("UNSUPPORTED", start);
        }
        boolean includeCompletions = Boolean.TRUE.equals(dto.getIncludeCompletions());
        String diagnosticKey = includeCompletions ? null : cacheKey(dto.getScene(), content);
        if (diagnosticKey != null) {
            ScriptAnalyzeResultDTO cached = diagnosticCache.get(diagnosticKey);
            if (cached != null) {
                return copyOf(cached);
            }
        }
        String completionKey = includeCompletions && dto.getCursorLine() != null && dto.getCursorColumn() != null
                ? cacheKey(dto.getScene(), content) + ":" + dto.getCursorLine() + ":" + dto.getCursorColumn()
                : null;
        if (completionKey != null) {
            CachedResult cached = completionCache.get(completionKey);
            if (cached != null) {
                if (cached.expireAt() > System.currentTimeMillis()) {
                    ScriptAnalyzeResultDTO copy = copyOf(cached.result());
                    copy.setCostMs(System.currentTimeMillis() - start);
                    return copy;
                }
                completionCache.remove(completionKey);
            }
        }
        boolean acquired;
        try {
            acquired = permits.tryAcquire(ACQUIRE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return degrade("BUSY", start);
        }
        if (!acquired) {
            return degrade("BUSY", start);
        }
        try {
            CodeSpec codeSpec;
            try {
                codeSpec = profile.buildCodeSpec(content);
            } catch (Throwable e) {
                log.warn("脚本静态分析声明集构建失败: scene[{}] {}", dto.getScene(), e.getMessage());
                return degrade("UNSUPPORTED", start);
            }
            Future<ScriptAnalyzeResultDTO> future = com.openloom.common.utils.ThreadUtils.run(
                    () -> ScriptAnalyzer.analyze(codeSpec, dto.getCursorLine(), dto.getCursorColumn(),
                            includeCompletions));
            try {
                result = future.get(ANALYZE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                future.cancel(true);
                result = degrade("TIMEOUT", start);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                result = degrade("BUSY", start);
            } catch (Throwable e) {
                log.warn("脚本静态分析异常: scene[{}] {}", dto.getScene(), e.getMessage());
                result = degrade("UNSUPPORTED", start);
            }
        } finally {
            permits.release();
        }
        result.setCostMs(System.currentTimeMillis() - start);
        if (result.getDegraded() == null) {
            if (diagnosticKey != null) {
                diagnosticCache.put(diagnosticKey, result);
            }
            if (completionKey != null) {
                completionCache.put(completionKey, new CachedResult(result,
                        System.currentTimeMillis() + COMPLETION_CACHE_TTL_MS));
            }
        }
        return result;
    }

    /**
     * 构造降级结果
     *
     * @param reason 降级原因
     * @param start  开始时间
     * @return 空结果
     */
    private static ScriptAnalyzeResultDTO degrade(String reason, long start) {
        ScriptAnalyzeResultDTO result = new ScriptAnalyzeResultDTO();
        result.setDegraded(reason);
        result.setCostMs(System.currentTimeMillis() - start);
        return result;
    }

    /**
     * 复制缓存结果（避免调用方修改共享实例）
     *
     * @param cached 缓存结果
     * @return 副本
     */
    private static ScriptAnalyzeResultDTO copyOf(ScriptAnalyzeResultDTO cached) {
        ScriptAnalyzeResultDTO copy = new ScriptAnalyzeResultDTO();
        copy.setDegraded(cached.getDegraded());
        copy.setCostMs(cached.getCostMs());
        copy.setDiagnostics(cached.getDiagnostics() == null
                ? new ArrayList<>() : new ArrayList<>(cached.getDiagnostics()));
        copy.setCompletions(cached.getCompletions() == null
                ? new ArrayList<>() : new ArrayList<>(cached.getCompletions()));
        return copy;
    }

    /**
     * 构造诊断缓存键：场景 + 内容摘要
     *
     * @param scene   场景标识
     * @param content 脚本内容
     * @return 缓存键
     */
    private static String cacheKey(String scene, String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return scene + ":" + HexFormat.of().formatHex(hash, 0, 16);
        } catch (Exception e) {
            return scene + ":" + content.hashCode() + ":" + content.length();
        }
    }

    /**
     * 带过期时间的缓存结果
     *
     * @param result   分析结果
     * @param expireAt 过期时间戳（毫秒）
     */
    private record CachedResult(ScriptAnalyzeResultDTO result, long expireAt) {
    }
}
