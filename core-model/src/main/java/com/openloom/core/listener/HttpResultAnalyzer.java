package com.openloom.core.listener;

import org.noear.solon.validation.annotation.NotBlank;

public interface HttpResultAnalyzer {
    /**
     * 对Http请求结果进行分析，判断是否成功调用，用于后续接口记录以及是否要重推的判断依据
     * true表示接口调用成功，false表示失败
     * body内容提前判断过了，传递过来的肯定不为空
     * 建议通过接口配置的JsonPath和期望值进行判定，只有通过这个实现不了的情况下才用本方法
     */
    boolean analyze(@NotBlank String body);
}
