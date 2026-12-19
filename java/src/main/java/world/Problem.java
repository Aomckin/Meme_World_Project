package world;

import java.io.IOException;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

class Problem extends RuntimeException {
    final int status;
    final String code;
    final java.util.List<Long> unavailableItemIds;
    Problem(int status, String message) {
        this(status, switch (status) {
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            case 422 -> "INVALID_INPUT";
            case 503 -> "STORAGE_UNAVAILABLE";
            default -> "REQUEST_FAILED";
        }, message);
    }
    Problem(int status, String code, String message) { this(status, code, message, java.util.List.of()); }
    Problem(int status, String code, String message, java.util.List<Long> unavailableItemIds) {
        super(message);
        this.status = status;
        this.code = code;
        this.unavailableItemIds = unavailableItemIds;
    }
    static Problem missing() { return new Problem(404, "未找到可用的馆藏或收藏。"); }
}

@RestControllerAdvice
class Errors {
    @ExceptionHandler(Problem.class)
    ResponseEntity<?> problem(Problem p) {
        return ResponseEntity.status(p.status).body(Map.of("message", p.getMessage(), "code", p.code,
            "unavailableItemIds", p.unavailableItemIds));
    }

    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
        org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    ResponseEntity<?> malformed() {
        return problem(new Problem(400, "INVALID_INPUT", "请检查请求格式和字段类型。"));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<?> size() {
        return problem(new Problem(413, "图片不能超过 8 MiB。"));
    }

    @ExceptionHandler({DataAccessException.class, IOException.class})
    ResponseEntity<?> storage(Exception failure) {
        LoggerFactory.getLogger(Errors.class).error("Storage operation failed", failure);
        return problem(new Problem(503, "存储暂不可用，请稍后核对结果。"));
    }
}
