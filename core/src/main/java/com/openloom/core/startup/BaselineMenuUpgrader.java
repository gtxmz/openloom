package com.openloom.core.startup;

import com.openloom.core.service.menu.IMenuService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;

/**
 * 存量库菜单基线修正器：启动期把历史环境的旧形态菜单行修正为当前基线形态。
 *
 * <p>种子导入采用「按主键补齐、已存在的行不更新」策略（见 {@link SeedDataInitializer}），
 * 存量库中已存在的旧形态菜单不会被种子覆盖，因此由本类在每次启动时做一次幂等修正。
 * 具体修正语句与写后缓存失效统一由 {@link IMenuService#upgradeLegacyMessageMenu()} 负责。</p>
 *
 * <p>执行时机：{@code @Init} 在表结构同步与种子导入之后执行，全新环境此时已由种子写入当前形态；
 * WHERE 条件精确命中旧形态，修正过的环境与全新环境均不命中（影响 0 行），天然幂等、多节点并发安全；
 * sys_menu 不在配置同步清单内，正式区冻结守卫不拦截。修正失败只记录错误日志，不阻断启动。</p>
 */
@XSlf4j
@Component
public class BaselineMenuUpgrader {
    @Inject
    private IMenuService menuService;

    /**
     * 启动期执行存量菜单修正
     */
    @Init
    public void upgradeMessageMenu() {
        try {
            var rows = menuService.upgradeLegacyMessageMenu();
            if (rows > 0) {
                log.info("存量菜单修正：移动端「消息」菜单已由动态页面改为原生页面组件，影响行数={}", rows);
            }
        } catch (Exception e) {
            log.error("存量菜单修正失败：移动端「消息」菜单保持原样", e);
        }
    }
}
