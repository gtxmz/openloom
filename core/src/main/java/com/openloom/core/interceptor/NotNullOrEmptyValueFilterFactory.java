package com.openloom.core.interceptor;

import com.easy.query.core.expression.builder.core.NotNullOrEmptyValueFilter;
import com.easy.query.core.expression.builder.core.ValueFilter;
import com.easy.query.core.expression.builder.core.ValueFilterFactory;

/**
 * 全局设置查询条件的值过滤器，将值为空字符串或者null的过滤掉，使得写查询条件的时候可以减少很多判断
 */
public class NotNullOrEmptyValueFilterFactory implements ValueFilterFactory {
    @Override
    public ValueFilter getQueryValueFilter() {
        return NotNullOrEmptyValueFilter.DEFAULT;
    }

    @Override
    public ValueFilter getInsertValueFilter() {
        return NotNullOrEmptyValueFilter.DEFAULT;
    }

    @Override
    public ValueFilter getExecuteValueFilter() {
        return NotNullOrEmptyValueFilter.DEFAULT;
    }

    @Override
    public ValueFilter getUpdateValueFilter() {
        return NotNullOrEmptyValueFilter.DEFAULT;
    }

    @Override
    public ValueFilter getDeleteValueFilter() {
        return NotNullOrEmptyValueFilter.DEFAULT;
    }
}
