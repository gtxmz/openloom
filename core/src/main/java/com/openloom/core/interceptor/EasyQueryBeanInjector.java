package com.openloom.core.interceptor;

import com.easy.query.solon.integration.DbManager;
import com.easy.query.solon.integration.holder.EasyQueryHolder;
import com.openloom.common.utils.StringUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.BeanInjector;
import org.noear.solon.core.VarHolder;
import org.noear.solon.core.exception.InjectionException;

import javax.sql.DataSource;

/**
 * 给Inject添加EasyQuery相关实例（EasyEntityQuery、EasyQueryClient、QueryConfiguration、QueryRuntimeContext）的注入能力
 */
@XSlf4j
public class EasyQueryBeanInjector implements BeanInjector<Inject> {
    @Override
    public void doInject(VarHolder vh, Inject anno) {
        //设置为必须注入成功，如果注入失败则抛出错误
        vh.required(true);
        //anno.value()为空则获取默认数据源（按DataSource.class类型注册的Bean），其他的按名字获取数据源
        Object nameOrType = StringUtils.isEmpty(anno.value()) ? DataSource.class : anno.value();
        //此时Bean还没初始化完成，所以要异步获取Bean包装器，然后再注入到字段中
        vh.context().getWrapAsync(nameOrType, dsBw -> {
            if (dsBw.raw() instanceof DataSource) {
                //根据数据源的Bean包装器获取或创建EasyQueryHolder，holder中包含了EasyEntityQuery、EasyQueryClient等实例
                EasyQueryHolder holder = DbManager.get(dsBw);
                if (holder != null) {
                    log.debug("注入EasyQuery实例：{}", vh.getFullName());
                    holder.injectTo(vh);
                } else {
                    throw new InjectionException("Field injection failed: " + vh.getFullName());
                }
            }
        });
    }
}
