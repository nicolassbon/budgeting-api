package dio.budgeting.infraestructure.http.v1;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackages = "dio.budgeting.infraestructure.http.v1")
public class V1ExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(V1ExceptionHandler.class);

    @ExceptionHandler(V1ValidationException.class)
    public ResponseEntity<V1Problem> handleValidation(V1ValidationException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new V1Problem("Bad Request", HttpStatus.BAD_REQUEST.value(), exception.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<V1Problem> handleUnreadableBody(HttpMessageNotReadableException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new V1Problem("Bad Request", HttpStatus.BAD_REQUEST.value(), "Invalid request body"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<V1Problem> handleUnexpected(Exception exception) {
        log.error("Unexpected failure handling /v1 request", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(new V1Problem("Internal Server Error", HttpStatus.INTERNAL_SERVER_ERROR.value()));
    }
}
