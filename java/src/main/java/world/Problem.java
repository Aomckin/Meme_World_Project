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
    Problem(int status, String message) {
        super(message);
        this.status = status;
    }
    static Problem missing() { return new Problem(404, "未找到可用的馆藏或收藏。"); }
}

@RestControllerAdvice
class Errors {
    @ExceptionHandler(Problem.class)
    ResponseEntity<?> problem(Problem p) {
        return ResponseEntity.status(p.status).body(Map.of("message", p.getMessage()));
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
