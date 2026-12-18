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

import java.lang.reflect.Type;

/**
 * {@link CachePut} 注解的拦截实现：方法成功执行后用返回值更新缓存。
 */
@XSlf4j
public class CachePutInterceptor implements MethodInterceptor {
    private volatile ICacheService cacheService;
    private volatile boolean warned;

    public CachePutInterceptor() {
        BeanUtils.getBeanAsync(ICacheService.class, service -> cacheService = service);
    }

    @Override
    public Object doIntercept(Invocation inv) throws Throwable {
        if (!inv.context().app().enableCaching()) {
            return inv.invoke();
        }
        CachePut anno = inv.getMethodAnnotation(CachePut.class);
        if (anno == null) {
            return inv.invoke();
        }
        CacheAnnotationChecker.warnIfMixed(inv, "CachePut", Cache.class, CacheRemove.class);

        Object result = inv.invoke();

        ICacheService service = cacheService;
        if (service == null) {
            if (!warned) {
                warned = true;
                log.warn("==> 缓存服务尚未就绪，@CachePut 本次未执行缓存更新");
            }
            return result;
        }

        String key = StringUtils.isNotEmpty(anno.key()) ? SnelUtil.evalTmpl(anno.key(), inv) : "";
        String tags = StringUtils.isNotEmpty(anno.tags()) ? SnelUtil.evalTmpl(anno.tags(), inv) : "";
        Type type = inv.method().getGenericReturnType();
        if (type == null) {
            type = inv.method().getReturnType();
        }
        OpenloomCacheExecutor.put(service, key, type, anno.seconds(), tags, result);
        return result;
    }
}
