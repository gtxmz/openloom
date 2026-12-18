package com.openloom.core.domain.dypage;

import com.openloom.common.constant.HttpStatus;
import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动态页面分享守卫测试：不存在/已停用/关闭分享/文件夹一律607拒绝，登录要求原样透传。
 */
class DynamicPageShareGuardTest {
    @Test
    void missingPageIsRejectedAsShareClosed() {
        var e = assertThrows(BusinessException.class, () -> DynamicPageShareGuard.requireAvailable(null));
        assertEquals(HttpStatus.SHARE_CLOSED, e.getCode().intValue());
    }

    @Test
    void disabledPageIsRejectedAsShareClosed() {
        var dto = new SysDynamicPageDTO();
        dto.setEnable(false);
        var e = assertThrows(BusinessException.class, () -> DynamicPageShareGuard.requireAvailable(dto));
        assertEquals(HttpStatus.SHARE_CLOSED, e.getCode().intValue());
    }

    @Test
    void enabledPagePassesAvailabilityCheck() {
        var dto = new SysDynamicPageDTO();
        dto.setEnable(true);
        DynamicPageShareGuard.requireAvailable(dto);
    }

    @Test
    void dirIsRejectedAsShareClosed() {
        var dto = new SysDynamicPageDTO();
        dto.setIsDir(true);
        dto.setShareable(true);
        var e = assertThrows(BusinessException.class, () -> DynamicPageShareGuard.requireLogin(dto));
        assertEquals(HttpStatus.SHARE_CLOSED, e.getCode().intValue());
    }

    @Test
    void shareableFalseIsRejectedAsShareClosed() {
        var dto = new SysDynamicPageDTO();
        dto.setIsDir(false);
        dto.setShareable(false);
        var e = assertThrows(BusinessException.class, () -> DynamicPageShareGuard.requireLogin(dto));
        assertEquals(HttpStatus.SHARE_CLOSED, e.getCode().intValue());
    }

    @Test
    void shareLoginRequiredIsReturned() {
        var dto = new SysDynamicPageDTO();
        dto.setIsDir(false);
        dto.setShareable(true);
        dto.setShareLoginRequired(true);
        assertTrue(DynamicPageShareGuard.requireLogin(dto));
    }

    @Test
    void anonymousShareIsAllowed() {
        var dto = new SysDynamicPageDTO();
        dto.setIsDir(false);
        dto.setShareable(true);
        dto.setShareLoginRequired(false);
        assertFalse(DynamicPageShareGuard.requireLogin(dto));
    }
}
