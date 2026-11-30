package org.dromara.heron.domain;

import lombok.Getter;

import java.io.Serial;

/**
 * 明确业务失败，携带受限 HTTP 状态与稳定错误码。
 * ServiceException 为 final，无法继承，因此由 Heron 控制器范围自行映射。
 */
@Getter
public class HeronBusinessException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 映射到响应的 HTTP 状态码。 */
    private final int status;
    /** 稳定错误码：只进日志与排查，不进入响应体。 */
    private final String code;

    /**
     * @param status  HTTP 状态码
     * @param code    稳定错误码
     * @param message 人可读原因，进入响应体
     */
    public HeronBusinessException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    /**
     * @param status  HTTP 状态码
     * @param code    稳定错误码
     * @param message 人可读原因，进入响应体
     * @param cause   底层异常，仅用于日志与堆栈
     */
    public HeronBusinessException(int status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }
}
