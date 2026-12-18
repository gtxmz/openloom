package com.openloom.core.domain.dypage;

import com.openloom.common.constant.HttpStatus;
import com.openloom.common.exception.BusinessException;

/**
 * 动态页面分享访问守卫：分享开关校验的单一事实源。
 * <p>
 * 分享入口只按页面自身的分享配置判定，永不回落到菜单授权分支；
 * 页面不存在、已停用、为文件夹或分享未开启时统一以607拒绝，供拦截器与新分享接口共用，避免两处条件分叉。
 */
public final class DynamicPageShareGuard {

    /**
     * 工具类私有构造
     */
    private DynamicPageShareGuard() {
    }

    /**
     * 校验分享页面存在且已启用
     *
     * @param dto 动态页面配置（不存在时为null）
     * @throws BusinessException 页面不存在或已停用（enable不为true）时抛出607
     */
    public static void requireAvailable(SysDynamicPageDTO dto) {
        if (dto == null) {
            throw new BusinessException(HttpStatus.SHARE_CLOSED, "该动态页面不存在，分享链接已失效");
        }
        if (!Boolean.TRUE.equals(dto.getEnable())) {
            throw new BusinessException(HttpStatus.SHARE_CLOSED, "该动态页面已停用，分享链接已失效");
        }
    }

    /**
     * 校验页面可用于分享访问，并返回该分享是否要求登录
     *
     * @param dto 动态页面配置
     * @return 是否需要登录（true=需登录，匿名不可访问；false=允许匿名访问）
     * @throws BusinessException 页面为文件夹或未开启分享时抛出607
     */
    public static boolean requireLogin(SysDynamicPageDTO dto) {
        if (Boolean.TRUE.equals(dto.getIsDir()) || !Boolean.TRUE.equals(dto.getShareable())) {
            throw new BusinessException(HttpStatus.SHARE_CLOSED, "该动态页面未开启分享功能，分享链接已失效");
        }
        return Boolean.TRUE.equals(dto.getShareLoginRequired());
    }
}
