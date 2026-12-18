package com.openloom.admin;

import com.openloom.common.constant.ConfigKey;
import com.openloom.core.annotation.auth.AuthIgnore;
import com.openloom.core.startup.StartupWarmup;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.SolonMain;
import org.noear.solon.scheduling.annotation.EnableScheduling;

import java.io.File;

@XSlf4j
@SolonMain
@Controller
@EnableScheduling
public class App {
    // 外部配置文件的名称，与最终的jar包在同一目录，若存在该配置文件则就会被加载
    private static final String CONFIG_FILE_NAME = "config.yml";

    static void main(String[] args) {
        long startNanos = System.nanoTime();
        Solon.start(App.class, args, app -> {
            File file = new File(CONFIG_FILE_NAME);
            if (file.exists() && file.isFile()) {
                log.info("加载外部配置文件：{}", CONFIG_FILE_NAME);
                app.cfg().loadAdd(file.toURI().toURL());
            }
        });
        // 启动完成后台预热 jvector，避免首次向量检索同步等待
        StartupWarmup.afterStarted();
        // 先截断到毫秒（整数运算），再换算为秒（浮点运算），避免浮点表达式里混入整数除法
        long costMillis = (System.nanoTime() - startNanos) / 1_000_000L;
        float cost = costMillis / 1_000F;
        var msg = """
                          ____     _____     ______    _   _    _          ____      ____     __  __
                         / __ \\   |  __ \\   |  ____|  | \\ | |  | |        / __ \\    / __ \\   |  \\/  |
                        | |  | |  | |__) |  | |__     |  \\| |  | |       | |  | |  | |  | |  | \\  / |
                        | |  | |  |  ___/   |  __|    | . ` |  | |       | |  | |  | |  | |  | |\\/| |
                        | |__| |  | |       | |____   | |\\  |  | |____   | |__| |  | |__| |  | |  | |
                         \\____/   |_|       |______|  |_| \\_|  |______|   \\____/    \\____/   |_|  |_|
                                                                                                    V"""
                + Solon.cfg().getProperty(ConfigKey.VERSION);
        log.info(msg);
        log.info("==> 系统启动成功，耗时：{}秒", cost);
    }

    @Get
    @Mapping("/")
    @AuthIgnore
    public String index() {
        return "请通过前端访问";
    }
}