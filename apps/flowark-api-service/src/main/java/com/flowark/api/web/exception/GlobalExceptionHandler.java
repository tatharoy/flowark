package com.flowark.api.web.exception;

import com.flowark.api.support.LogText;
import com.flowark.model.common.ErrorResponse;
import com.flowark.model.common.FieldErrorDetail;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.mapping.PropertyReferenceException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> notFound(ResourceNotFoundException e, HttpServletRequest request) {
        rejected(request, HttpStatus.NOT_FOUND, e.getMessage());
        return build(HttpStatus.NOT_FOUND, e.getMessage(), List.of());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> noResource(NoResourceFoundException e, HttpServletRequest request) {
        rejected(request, HttpStatus.NOT_FOUND, "no such resource");
        return build(HttpStatus.NOT_FOUND, "Resource not found", List.of());
    }

    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<ErrorResponse> unauthorized(UnauthorizedException e, HttpServletRequest request) {
        rejected(request, HttpStatus.UNAUTHORIZED, e.getMessage());
        return build(HttpStatus.UNAUTHORIZED, e.getMessage(), List.of());
    }

    /** The agent service no longer has the run (finished, cancelled or the service is down). */
    @ExceptionHandler(com.flowark.api.agent.AgentUnavailableException.class)
    public ResponseEntity<ErrorResponse> agentGone(com.flowark.api.agent.AgentUnavailableException e,
                                                   HttpServletRequest request) {
        rejected(request, HttpStatus.NOT_FOUND, e.getMessage());
        return build(HttpStatus.NOT_FOUND, "The run is not active any more", List.of());
    }

    @ExceptionHandler(ServiceUnavailableException.class)
    public ResponseEntity<ErrorResponse> unavailable(ServiceUnavailableException e, HttpServletRequest request) {
        rejected(request, HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        return build(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage(), List.of());
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<ErrorResponse> conflict(ConflictException e, HttpServletRequest request) {
        rejected(request, HttpStatus.CONFLICT, withDetails(e.getMessage(), e.getDetails()));
        List<FieldErrorDetail> details = e.getDetails().stream().map(d -> new FieldErrorDetail(null, d)).toList();
        return build(HttpStatus.CONFLICT, e.getMessage(), details);
    }

    /**
     * The service's own checks should have answered with a clear conflict, so this is a case they missed: the client
     * gets a 409, but the log gets an ERROR with the stack trace.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> integrity(DataIntegrityViolationException e, HttpServletRequest request) {
        LOG.error("{} failed with a data integrity violation: {}", operation(request),
                e.getClass().getSimpleName(), e);
        return build(HttpStatus.CONFLICT, "The request conflicts with existing data", List.of());
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<ErrorResponse> badRequest(BadRequestException e, HttpServletRequest request) {
        rejected(request, HttpStatus.BAD_REQUEST, withDetails(e.getMessage(), e.getDetails().stream()
                .map(d -> d.field() == null ? d.message() : d.field() + ": " + d.message()).toList()));
        return build(HttpStatus.BAD_REQUEST, e.getMessage(), e.getDetails());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> invalid(MethodArgumentNotValidException e, HttpServletRequest request) {
        List<FieldErrorDetail> details = e.getBindingResult().getAllErrors().stream()
                .map(error -> {
                    String field = error instanceof org.springframework.validation.FieldError fe
                            ? fe.getField() : error.getObjectName();
                    return new FieldErrorDetail(field, error.getDefaultMessage());
                })
                .toList();
        rejected(request, HttpStatus.BAD_REQUEST, "validation failed, "
                + details.stream().map(d -> d.field() + ": " + d.message()).collect(Collectors.joining("; ")));
        return build(HttpStatus.BAD_REQUEST, "Validation failed", details);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> constraint(ConstraintViolationException e, HttpServletRequest request) {
        List<FieldErrorDetail> details = e.getConstraintViolations().stream()
                .map(v -> new FieldErrorDetail(v.getPropertyPath().toString(), v.getMessage()))
                .toList();
        rejected(request, HttpStatus.BAD_REQUEST, "validation failed, "
                + details.stream().map(d -> d.field() + ": " + d.message()).collect(Collectors.joining("; ")));
        return build(HttpStatus.BAD_REQUEST, "Validation failed", details);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, MissingServletRequestPartException.class,
            PropertyReferenceException.class})
    public ResponseEntity<ErrorResponse> unreadable(Exception e, HttpServletRequest request) {
        rejected(request, HttpStatus.BAD_REQUEST, "malformed request or invalid parameters ("
                + e.getClass().getSimpleName() + ")");
        return build(HttpStatus.BAD_REQUEST, "The request is malformed or has invalid parameters", List.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> methodNotAllowed(HttpRequestMethodNotSupportedException e,
                                                          HttpServletRequest request) {
        rejected(request, HttpStatus.METHOD_NOT_ALLOWED, e.getMessage());
        return build(HttpStatus.METHOD_NOT_ALLOWED, e.getMessage(), List.of());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ErrorResponse> unsupportedMedia(HttpMediaTypeNotSupportedException e,
                                                          HttpServletRequest request) {
        rejected(request, HttpStatus.UNSUPPORTED_MEDIA_TYPE, e.getMessage());
        return build(HttpStatus.UNSUPPORTED_MEDIA_TYPE, e.getMessage(), List.of());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> tooLarge(MaxUploadSizeExceededException e, HttpServletRequest request) {
        rejected(request, HttpStatus.PAYLOAD_TOO_LARGE, "the uploaded file is too large");
        return build(HttpStatus.PAYLOAD_TOO_LARGE, "The uploaded file is too large", List.of());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> unexpected(Exception e, HttpServletRequest request) {
        LOG.error("{} failed: {}", operation(request), e.getClass().getName(), e);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred", List.of());
    }

    /**
     * A rejected request (4xx): one WARN line with the operation and the reason, for example
     * {@code createWorkflow rejected (404): Product 7 not found}. No exception object, so no stack trace; the request
     * id is in the log pattern.
     */
    private static void rejected(HttpServletRequest request, HttpStatus status, String reason) {
        LOG.warn("{} rejected ({}): {}", operation(request), status.value(), LogText.safe(reason));
    }

    private static String withDetails(String message, List<String> details) {
        return details.isEmpty() ? message : message + " (" + String.join("; ", details) + ")";
    }

    /**
     * The failed operation: its {@code operationId} from the OpenAPI annotation, else {@code Class.method}; for a
     * request that reached no controller, the method and path.
     */
    static String operation(HttpServletRequest request) {
        Object handler = request == null ? null : request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE);
        if (handler instanceof HandlerMethod method) {
            Operation operation = method.getMethodAnnotation(Operation.class);
            if (operation != null && !operation.operationId().isBlank()) {
                return operation.operationId();
            }
            return method.getBeanType().getSimpleName() + "." + method.getMethod().getName();
        }
        return request == null ? "request"
                : request.getMethod() + " " + LogText.safe(request.getRequestURI());
    }

    private ResponseEntity<ErrorResponse> build(HttpStatus status, String message, List<FieldErrorDetail> details) {
        ErrorResponse body = new ErrorResponse(Instant.now(), status.value(), status.getReasonPhrase(), message, details);
        return ResponseEntity.status(status).body(body);
    }
}
