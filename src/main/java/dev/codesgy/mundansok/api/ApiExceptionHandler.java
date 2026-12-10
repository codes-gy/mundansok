package dev.codesgy.mundansok.api;

import dev.codesgy.mundansok.common.ApiException;
import dev.codesgy.mundansok.common.RetryAfterException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 오류는 RFC 9457 Problem Details로 내려 주고, 화면이 분기할 수 있게 code를 붙인다 */
@RestControllerAdvice
public class ApiExceptionHandler {

    /** 기다려야 하는 요청(로그인 지연 · 가입 제한): 몇 초 뒤에 다시 하면 되는지 Retry-After로 알려 준다 */
    @ExceptionHandler(RetryAfterException.class)
    public ResponseEntity<ProblemDetail> handle(RetryAfterException e) {
        return ResponseEntity.status(e.status())
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()))
                .body(problem(e.status(), e.code(), e.getMessage()));
    }

    @ExceptionHandler(ApiException.class)
    public ProblemDetail handle(ApiException e) {
        return problem(e.status(), e.code(), e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handle(MethodArgumentNotValidException e) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "입력값을 확인해 주세요");
    }

    /** 동시 요청으로 유니크 제약 등에 걸린 경우. 500 대신 다시 시도하라는 409를 Problem Details로 준다 */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handle(DataIntegrityViolationException e) {
        return problem(HttpStatus.CONFLICT, "CONFLICT", "같은 요청이 동시에 처리됐어요. 잠시 후 다시 시도해 주세요");
    }

    private static ProblemDetail problem(HttpStatus status, String code, String message) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, message);
        problem.setProperty("code", code);
        return problem;
    }
}
