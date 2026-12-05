package dev.codesgy.mundansok.common;

import java.time.Duration;
import org.springframework.http.HttpStatus;

/** 잠시 뒤에 다시 시도해야 하는 요청 오류. 응답에 Retry-After(초) 헤더를 붙인다 */
public class RetryAfterException extends ApiException {

    private final Duration retryAfter;

    public RetryAfterException(HttpStatus status, String code, String message, Duration retryAfter) {
        super(status, code, message);
        this.retryAfter = retryAfter;
    }

    /** Retry-After 헤더 값(초, 올림, 최소 1) */
    public long retryAfterSeconds() {
        return Math.max(1, (retryAfter.toMillis() + 999) / 1000);
    }
}
