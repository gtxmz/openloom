package com.openloom.core.script;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 超时预算栈测试：钉住 ThreadLocal 栈的恢复、粘性与嵌套继承语义。
 * <p>
 * 这些语义是超时机制的正确性根基：close 不还原会污染后续执行（线程池复用线程时尤其致命）；
 * 无粘性会被脚本 catch(Throwable) 吞掉单次异常后继续执行；嵌套不继承会让内层脚本超外层预算。
 */
class ScriptDeadlineTest {

    @Test
    void noBudgetMeansNoCheck() {
        //无预算（非脚本路径）时检查点放行
        assertDoesNotThrow(ScriptDeadline::check);
    }

    @Test
    void closeRestoresPreviousScope() {
        //关闭预算后恢复无预算状态
        try (ScriptDeadline.Scope ignored = ScriptDeadline.open(ScriptScene.CONFIG_VALIDATE)) {
            assertDoesNotThrow(ScriptDeadline::check);
        }
        assertDoesNotThrow(ScriptDeadline::check);
    }

    @Test
    void expiresStickilyAndRestoresOnClose() throws InterruptedException {
        //超时触发后同档内持续抛出（粘性），关闭后恢复
        try (ScriptDeadline.Scope ignored = ScriptDeadline.open(ScriptScene.CONFIG_VALIDATE)) { //3000ms
            Thread.sleep(3300);
            assertThrows(ScriptTimeoutException.class, ScriptDeadline::check);
            //粘性：脚本以 catch(Throwable) 吞掉第一次异常后，后续检查点仍抛出
            assertThrows(ScriptTimeoutException.class, ScriptDeadline::check);
        }
        assertDoesNotThrow(ScriptDeadline::check);
    }

    @Test
    void nestedScopeInheritsEarlierDeadline() throws InterruptedException {
        //嵌套预算取更早截止：内层场景阈值更长时仍继承外层的截止时间
        try (ScriptDeadline.Scope outer = ScriptDeadline.open(ScriptScene.CONFIG_VALIDATE)) { //3000ms
            Thread.sleep(2000);
            try (ScriptDeadline.Scope inner = ScriptDeadline.open(ScriptScene.TASK)) { //300000ms，须继承外层
                assertDoesNotThrow(ScriptDeadline::check);
                Thread.sleep(1500);
                ScriptTimeoutException e = assertThrows(ScriptTimeoutException.class, ScriptDeadline::check);
                //抛出方为内层档（记录内层场景名）
                assertEquals("TASK", e.getSceneName());
            }
            //内层关闭后外层预算已超：检查点继续抛（外层档）
            ScriptTimeoutException e = assertThrows(ScriptTimeoutException.class, ScriptDeadline::check);
            assertEquals("CONFIG_VALIDATE", e.getSceneName());
        }
        assertDoesNotThrow(ScriptDeadline::check);
    }

    @Test
    void recordTimeoutOverridesSceneDefault() throws InterruptedException {
        //记录级超时覆盖场景默认：TASK 默认300000ms，记录级1秒应提前中断，异常文案带实际生效阈值
        try (ScriptDeadline.Scope ignored = ScriptDeadline.open(ScriptScene.TASK, 1)) {
            Thread.sleep(1200);
            ScriptTimeoutException e = assertThrows(ScriptTimeoutException.class, ScriptDeadline::check);
            assertEquals(1000L, e.getTimeoutMs());
            assertEquals("TASK", e.getSceneName());
        }
        assertDoesNotThrow(ScriptDeadline::check);
    }

    @Test
    void recordTimeoutLargerThanSceneDefaultWins() throws InterruptedException {
        //记录级长于场景默认时同样覆盖：CONFIG_VALIDATE 默认3000ms，记录级10秒应继续放行
        try (ScriptDeadline.Scope ignored = ScriptDeadline.open(ScriptScene.CONFIG_VALIDATE, 10)) {
            Thread.sleep(3300);
            assertDoesNotThrow(ScriptDeadline::check);
        }
    }

    @Test
    void nullOrNonPositiveTimeoutFallsBackToSceneDefault() throws InterruptedException {
        //记录级为空或非正数时按场景默认
        assertFallsBackToDefault(null);
        assertFallsBackToDefault(0);
    }

    /**
     * 验证记录级超时为空/非正数时回落场景默认：
     * 外层记录级1秒先行截止，内层传给定记录级值——内层档阈值须为场景默认3000ms（而非按0毫秒立即超时）
     *
     * @param recordTimeout 内层记录级超时（秒），null或非正数
     */
    private void assertFallsBackToDefault(Integer recordTimeout) throws InterruptedException {
        try (ScriptDeadline.Scope outer = ScriptDeadline.open(ScriptScene.TASK, 1)) { //外层记录级1000ms
            Thread.sleep(1200);
            try (ScriptDeadline.Scope inner = ScriptDeadline.open(ScriptScene.CONFIG_VALIDATE, recordTimeout)) {
                ScriptTimeoutException e = assertThrows(ScriptTimeoutException.class, ScriptDeadline::check);
                assertEquals(3000L, e.getTimeoutMs());
                assertEquals("CONFIG_VALIDATE", e.getSceneName());
            }
        }
    }
}
