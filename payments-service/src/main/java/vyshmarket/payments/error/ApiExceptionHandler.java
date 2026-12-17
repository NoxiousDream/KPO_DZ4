package vyshmarket.payments.error;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import vyshmarket.payments.api.dto.ErrorResponseDto;

import java.time.Instant;
import java.util.stream.Collectors;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final String serviceName;

    public ApiExceptionHandler(@Value("${spring.application.name:payments-service}") String serviceName) {
        this.serviceName = serviceName;
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ErrorResponseDto> handleNotFound(NotFoundException ex, HttpServletRequest request) {
        return build(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", ex.getMessage(),
                "Сначала создайте счёт: POST /api/accounts", request);
    }

    @ExceptionHandler(AccountAlreadyExistsException.class)
    public ResponseEntity<ErrorResponseDto> handleExists(AccountAlreadyExistsException ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "ACCOUNT_ALREADY_EXISTS", ex.getMessage(),
                "Используйте GET /api/accounts/balance", request);
    }

    @ExceptionHandler(ConcurrentUpdateException.class)
    public ResponseEntity<ErrorResponseDto> handleConcurrent(ConcurrentUpdateException ex, HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "CONCURRENT_UPDATE", ex.getMessage(),
                "Повторите запрос — баланс не был изменён", request);
    }

    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<ErrorResponseDto> handleValidation(ValidationException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", ex.getMessage(), null, request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponseDto> handleBodyValidation(MethodArgumentNotValidException ex,
                                                                 HttpServletRequest request) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(e -> e.getField() + ": " + e.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", message, null, request);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ErrorResponseDto> handleHeader(MissingRequestHeaderException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "MISSING_HEADER", ex.getMessage(),
                "Передайте заголовок X-User-Id", request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponseDto> handleBadBody(HttpMessageNotReadableException ex, HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "BAD_REQUEST_BODY", "Не удалось разобрать тело запроса",
                "Ожидается JSON вида {\"amount\": 100.00}", request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponseDto> handleIntegrity(DataIntegrityViolationException ex, HttpServletRequest request) {
        log.error("Нарушение ограничения БД", ex);
        return build(HttpStatus.CONFLICT, "CONSTRAINT_VIOLATION",
                "Операция нарушает ограничение данных", "Повторите запрос позже", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponseDto> handleOther(Exception ex, HttpServletRequest request) {
        if (ex instanceof ErrorResponse springError) {
            return build(springError.getStatusCode(), "REQUEST_ERROR", ex.getMessage(), null, request);
        }
        log.error("Непредвиденная ошибка Payments", ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "Внутренняя ошибка сервиса оплат", "Повторите запрос позже", request);
    }

    private ResponseEntity<ErrorResponseDto> build(HttpStatusCode status, String error, String message,
                                                   String hint, HttpServletRequest request) {
        return ResponseEntity.status(status).body(new ErrorResponseDto(
                Instant.now(), status.value(), error, serviceName, message, hint, request.getRequestURI()));
    }
}