package com.openloom.core.service.impl.res;

import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.service.res.IResService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.utils.ContextUtils;
import lombok.extern.slf4j.XSlf4j;
import org.jspecify.annotations.Nullable;
import org.noear.solon.Solon;

import java.util.ArrayList;
import java.util.List;

/**
 * 资源工具类
 */
@XSlf4j
public class ResSupport {
    private static final ThreadLocal<Boolean> allRes = new ThreadLocal<>();
    private static IResService resService;

    static {
        BeanUtils.getBeanAsync(IResService.class, bean -> resService = bean);
    }

    /**
     * 获取当前用户拥有的资源ID列表，null表示有所有权限，空数组表示没有任何权限
     */
    @Nullable
    public static List<Long> getResourceIds() {
        AssertUtils.notNull(resService, "未找到Bean[IResService.class]");
        //如果放开了允许访问所有资源则直接返回null
        if (allRes.get() != null && allRes.get()) {
            return null;
        }
        try {
            if (!ContextUtils.isWebRequest()) {
                //非web环境下（如定时任务中）不具备任何权限，除非手动放开
                return new ArrayList<>();
            }
            var userInfo = AuthSupport.getUserInfo();
            if (userInfo != null) {
                //是管理员则返回null
                if (userInfo.isCompAdmin() || userInfo.isSuperAdmin()) {
                    return null;
                }
                return resService.getIdListByUserId(userInfo.getUserId());
            } else {//一般不会到这边，如果到了就返回空数组表示没任何权限
                return new ArrayList<>();
            }
        } catch (Exception e) {
            log.error("获取资源ID列表失败", e);
            log.error("当前账号：{}", AuthSupport.getUserInfo() == null ? "null" : AuthSupport.getUserInfo().getUserName());
            return new ArrayList<>();
        }
    }

    /**
     * 设置当前允许访问所有资源，用完后要及时调用resetAllowAllResources
     */
    public static void setAllowAllResources() {
        allRes.set(true);
    }

    /**
     * 取消设置当前允许访问所有资源
     */
    public static void resetAllowAllResources() {
        allRes.remove();
    }
}
