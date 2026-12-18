package com.openloom.core.interceptor;

import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CachePut;
import com.openloom.common.annotation.CacheRemove;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.service.cache.ICacheService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.core.aspect.Invocation;
import org.noear.solon.core.aspect.MethodInterceptor;
import org.noear.solon.core.util.SnelUtil;

/**
 * {@link CacheRemove} 注解的拦截实现：方法成功执行后按 key 与标签清理缓存。
 */
@XSlf4j
public class CacheRemoveInterceptor implements MethodInterceptor {
    private volatile ICacheService cacheService;
    private volatile boolean warned;

    public CacheRemoveInterceptor() {
        BeanUtils.getBeanAsync(ICacheService.class, service -> cacheService = service);
    }

    @Override
    public Object doIntercept(Invocation inv) throws Throwable {
        if (!inv.context().app().enableCaching()) {
            return inv.invoke();
        }
        CacheRemove anno = inv.getMethodAnnotation(CacheRemove.class);
        if (anno == null) {
            return inv.invoke();
        }
        CacheAnnotationChecker.warnIfMixed(inv, "CacheRemove", Cache.class, CachePut.class);

        Object result = inv.invoke();

        ICacheService service = cacheService;
        if (service == null) {
            if (!warned) {
                warned = true;
                log.warn("==> 缓存服务尚未就绪，@CacheRemove 本次未执行缓存清理");
            }
            return result;
        }

        String keys = StringUtils.isNotEmpty(anno.keys()) ? SnelUtil.evalTmpl(anno.keys(), inv) : "";
        String tags = StringUtils.isNotEmpty(anno.tags()) ? SnelUtil.evalTmpl(anno.tags(), inv) : "";
        OpenloomCacheExecutor.remove(service, keys, tags);
        return result;
    }
}
