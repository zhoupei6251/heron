package org.dromara.heron.controller;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.R;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 只接管 Heron 控制器的明确异常，其余异常保持基座兜底语义。
 *
 * <p>只作用于 {@code org.dromara.heron.controller} 包且优先级最高，避免业务异常先被基座的
 * 通用处理器接走；响应体只透出消息，稳定错误码只写日志。
 */
@Slf4j
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = "org.dromara.heron.controller")
public class HeronExceptionHandler {

    /**
     * 对象不存在或越权统一回 404 且消息固定，不暴露资源是否存在。
     *
     * @param e Heron 对象级访问异常
     * @return 404 + {@code R.fail(404, "资源不存在")}
     */
    @ExceptionHandler(HeronAccessException.class)
    public ResponseEntity<R<Void>> handleAccess(HeronAccessException e) {
        return ResponseEntity.status(404).body(R.fail(404, "资源不存在"));
    }

    /**
     * 按业务异常自带的状态与消息返回；错误码只记日志，不放进响应体。
     *
     * @param e Heron 业务异常
     * @return 对应 HTTP 状态 + {@code R.fail(status, message)}
     */
    @ExceptionHandler(HeronBusinessException.class)
    public ResponseEntity<R<Void>> handleBusiness(HeronBusinessException e) {
        log.warn("生产业务失败: status={}, code={}", e.getStatus(), e.getCode());
        return ResponseEntity.status(e.getStatus()).body(R.fail(e.getStatus(), e.getMessage()));
    }
}
