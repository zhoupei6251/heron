package org.dromara.heron.app.controller.ops;

import org.dromara.common.core.domain.R;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.HeronErrorVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@DisplayName("Heron 错误契约：code 与 details 进响应")
class HeronExceptionHandlerTest {

    private final HeronExceptionHandler handler = new HeronExceptionHandler();

    @Test
    @DisplayName("业务异常透出稳定错误码，而不是只写日志")
    void exposesBusinessCode() {
        ResponseEntity<R<HeronErrorVo>> response =
            handler.handleBusiness(new HeronBusinessException(409, "run_cost_limit", "累计花费已达上限"));

        assertEquals(409, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals(409, response.getBody().getCode());
        assertEquals("run_cost_limit", response.getBody().getData().code());
        assertEquals(409, response.getBody().getData().details().get("httpStatus"));
    }

    @Test
    @DisplayName("五类可操作失败保持稳定 code")
    void keepsActionableCodes() {
        List<String> codes = List.of(
            "model_not_configured", "model_failed", "run_cost_limit", "gate_failed", "publish_need_reauth");
        for (String code : codes) {
            ResponseEntity<R<HeronErrorVo>> response =
                handler.handleBusiness(new HeronBusinessException(409, code, code));
            assertNotNull(response.getBody());
            assertEquals(code, response.getBody().getData().code());
        }
    }
}
