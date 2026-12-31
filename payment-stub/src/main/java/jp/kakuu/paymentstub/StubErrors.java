package jp.kakuu.paymentstub;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 入力が原因のエラーは 4xx で返す（500 にしない）。 */
@RestControllerAdvice
public class StubErrors {

    public static class BadRequest extends RuntimeException {
        public BadRequest(String message) {
            super(message);
        }
    }

    public static class NotFound extends RuntimeException {
        public NotFound(String message) {
            super(message);
        }
    }

    /** 支払額を超える返金・未払いの支払への返金（別紙4 の 422）。 */
    public static class Unprocessable extends RuntimeException {
        public Unprocessable(String message) {
            super(message);
        }
    }

    /** 同じ request_id で中身の違う返金、完了済みの支払をもう一度完了させる、など。 */
    public static class Conflict extends RuntimeException {
        public Conflict(String message) {
            super(message);
        }
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, String>> badRequest(Exception e) {
        return error(HttpStatus.BAD_REQUEST, "invalid_request", "request body is invalid");
    }

    @ExceptionHandler(BadRequest.class)
    ResponseEntity<Map<String, String>> badRequest(BadRequest e) {
        return error(HttpStatus.BAD_REQUEST, "invalid_request", e.getMessage());
    }

    @ExceptionHandler(NotFound.class)
    ResponseEntity<Map<String, String>> notFound(NotFound e) {
        return error(HttpStatus.NOT_FOUND, "not_found", e.getMessage());
    }

    @ExceptionHandler(Unprocessable.class)
    ResponseEntity<Map<String, String>> unprocessable(Unprocessable e) {
        return error(HttpStatus.UNPROCESSABLE_CONTENT, "unprocessable", e.getMessage());
    }

    @ExceptionHandler(Conflict.class)
    ResponseEntity<Map<String, String>> conflict(Conflict e) {
        return error(HttpStatus.CONFLICT, "conflict", e.getMessage());
    }

    /** 応答を保留し終えたあと。呼び出し側はこの前に読み取りタイムアウトしている想定。 */
    @ExceptionHandler(PaymentStore.NoResponse.class)
    ResponseEntity<Map<String, String>> noResponse(PaymentStore.NoResponse e) {
        return error(HttpStatus.GATEWAY_TIMEOUT, "no_response", e.getMessage());
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(Map.of("error", code, "message", message));
    }
}
