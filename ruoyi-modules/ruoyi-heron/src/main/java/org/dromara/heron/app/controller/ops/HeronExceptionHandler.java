package org.dromara.heron.app.controller.ops;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.R;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.HeronErrorVo;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 只接管 Heron 控制器的明确异常，其余异常保持基座兜底语义。
 *
 * <p>作用域是整个 {@code org.dromara.heron}，不再只盯 {@code app.controller}：
 * 后续控制器若按域下沉到 {@code intake} / {@code studio}，错误契约不能跟着丢。
 * 优先级最高，避免业务异常先被基座的通用处理器接走；响应体保留
 * {@code code/msg/data} 形状，{@code data} 里放稳定错误码与上下文，前端不再需要解析中文消息。
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = "org.dromara.heron")
public class HeronExceptionHandler {

    /**
     * 对象不存在或越权统一回 404 且消息固定，不暴露资源是否存在。
     *
     * @param e Heron 对象级访问异常
     * @return 404 + {@code R.fail(404, "资源不存在")}
     */
    @ExceptionHandler(HeronAccessException.class)
    public ResponseEntity<R<HeronErrorVo>> handleAccess(HeronAccessException e) {
        return ResponseEntity.status(404)
            .body(fail(404, "资源不存在", new HeronErrorVo("not_found", Map.of())));
    }

    /**
     * 按业务异常自带的状态与消息返回，同时透出稳定错误码与可定位上下文。
     *
     * @param e Heron 业务异常
     * @return 对应 HTTP 状态 + {@code R.fail(status, message, {code, details})}
     */
    @ExceptionHandler(HeronBusinessException.class)
    public ResponseEntity<R<HeronErrorVo>> handleBusiness(HeronBusinessException e) {
        log.warn("生产业务失败: status={}, code={}", e.getStatus(), e.getCode());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("httpStatus", e.getStatus());
        return ResponseEntity.status(e.getStatus())
            .body(fail(e.getStatus(), e.getMessage(), new HeronErrorVo(e.getCode(), details)));
    }

    /**
     * 沿用 {@code R} 的 {@code code/msg/data} 形状，避免为错误体单独引入全局响应类型。
     */
    private static R<HeronErrorVo> fail(int status, String message, HeronErrorVo error) {
        R<HeronErrorVo> body = R.ok(error);
        body.setCode(status);
        body.setMsg(message);
        return body;
    }
}
