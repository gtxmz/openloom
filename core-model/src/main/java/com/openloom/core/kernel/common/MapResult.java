package com.openloom.core.kernel.common;

import java.util.HashMap;

/**
 * 自定义Map类型的接口返回格式，其他格式的返回值会被自动包装成ApiResult，建议给第三方提供接口时当ApiResult没法满足要求才使用本类
 * 系统自用的接口不建议用ApiResult之外的其他格式，因为前端有对请求结果的拦截封装，会统一处理异常、登录失效等之类的
 * 支持链式调用，MapResult.create().put("","").put("","")
 */
public class MapResult extends HashMap<String, Object> {
    public static MapResult create(){
        return new MapResult();
    }
    public MapResult put(String key, Object val){
        super.put(key,val);
        return this;
    }
}
