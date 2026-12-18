package com.openloom.core.query;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static com.openloom.core.domain.bizQuery.BizQueryConstants.ERR_QUERY_DENIED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 只读门面越权钉子：模型未声明时必须在解析模型前直接拒绝，不能落到数据读取。
 * <p>本类只构造门面（不注入数据服务与元数据服务），因此全部用例都停在白名单校验之前，
 * 一旦实现把校验顺序改到取数之后，用例会因空指针而失败——这正是要防的越权通道。</p>
 */
class BizReadFacadeTest {
    /**
     * 主模型 primary_model 恒可读，跨模型只声明了 declared_model
     */
    private static BizReadFacade facade() {
        return new BizReadFacade(null, null, "primary_model", Set.of("declared_model"));
    }

    /**
     * 断言越权拒绝
     *
     * @param action 被断言的操作
     * @param hint   断言失败提示
     */
    private static void assertDenied(Runnable action, String hint) {
        var ex = assertThrows(BusinessException.class, action::run, hint);
        assertEquals(ERR_QUERY_DENIED, ex.getCode(), hint);
        assertTrue(ex.getMsg().contains("未声明模型"), hint + "：" + ex.getMsg());
    }

    @Test
    void rowRejectsUndeclaredModel() {
        assertDenied(() -> facade().row("other_model", 1L), "单行读取");
    }

    @Test
    void rowsRejectsUndeclaredModel() {
        assertDenied(() -> facade().rows("other_model", List.of(1L)), "按标识批读");
    }

    @Test
    void queryRejectsUndeclaredModel() {
        assertDenied(() -> facade().query("other_model", null), "条件查询");
    }

    @Test
    void countRejectsUndeclaredModel() {
        assertDenied(() -> facade().count("other_model", null), "条件统计");
    }

    @Test
    void rejectsBlankModelCode() {
        var ex = assertThrows(BusinessException.class, () -> facade().row("", 1L));
        assertEquals(ERR_QUERY_DENIED, ex.getCode());
        assertTrue(ex.getMsg().contains("模型编码不能为空"));
    }

    @Test
    void rowWithNullIdReturnsNull() {
        //空ID直接返回 null，不进入模型解析（门面不注入数据服务也能通过）
        assertNull(facade().row("primary_model", null));
    }

    @Test
    void blankPrimaryModelDoesNotPolluteWhitelist() {
        //空主模型不能把任意模型塞进白名单
        var facade = new BizReadFacade(null, null, "", Set.of("declared_model"));
        assertDenied(() -> facade.row("other_model", 1L), "空主模型");
    }
}
