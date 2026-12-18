package com.openloom.core.kernel.common;

/**
 * 自定义String类型的接口返回格式，最终不会被ApiResult包装
 */
public record StringResult(String result) {
}
