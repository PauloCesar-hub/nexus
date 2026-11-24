package com.nexus.api.shared.interfaces.rest;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Maps Spring MVC's own exceptions (bad JSON, wrong method, wrong media type,
 * unparseable path variable, unknown route, bean validation...) to the right
 * 4xx with our {@link ProblemResponse} body (ROADMAP 1.2).
 *
 * <p>Status codes come from {@link ResponseEntityExceptionHandler}, which
 * covers ~20 framework exceptions - including ones nobody thought to test.
 * We only replace the body.
 *
 * <p><b>Order matters - this advice must run BEFORE the module advices.</b>
 * Spring matches {@code @ExceptionHandler} on an exception's CAUSE too, and
 * many framework exceptions wrap an {@code IllegalArgumentException} (e.g. a
 * bad UUID in the path). Module advices used to handle that JDK type and won,
 * echoing the framework's message with internal Java types (found in ROADMAP
 * 1.2). They no longer handle broad JDK types (ROADMAP 1.6,
 * {@code DomainValidationException}), but this order stays as a safeguard. Hence {@code HIGHEST_PRECEDENCE} here, module advices
 * at {@code HIGHEST_PRECEDENCE + 10}, and the 500 catch-all
 * ({@code GlobalExceptionHandler}) last. This advice has NO catch-all, so
 * domain exceptions still reach their module advice.
 *
 * <p>Never put {@code ex.getMessage()} in a body here: framework messages leak
 * class names, library names and parser positions. Each error has a fixed
 * client-facing message.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class FrameworkExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(FrameworkExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        // ROADMAP 1.14: a list (a field can break several constraints - a map kept
        // only one, picked at random), each with a stable machine code (the
        // constraint name, e.g. "NotBlank") and an English message, sorted so
        // the same request always yields the same body.
        List<Map<String, String>> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .sorted(Comparator.comparing(FieldError::getField).thenComparing(FieldError::getCode,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .map(fe -> {
                    Map<String, String> error = new LinkedHashMap<>();
                    error.put("field", fe.getField());
                    error.put("code", fe.getCode());
                    error.put("message", fe.getDefaultMessage());
                    return error;
                })
                .toList();

        Map<String, Object> body =
                ProblemResponse.of(HttpStatus.BAD_REQUEST, "validation_failed", "Request validation failed.");
        body.put("fieldErrors", fieldErrors);
        return ResponseEntity.badRequest().headers(headers).body(body);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, @Nullable Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        HttpStatus status = HttpStatus.valueOf(statusCode.value());
        if (status.is5xxServerError()) {
            log.error("Framework exception mapped to {}", status.value(), ex);
        } else {
            log.debug("Client error {}: {}", status.value(), ex.getClass().getSimpleName());
        }
        String[] errorAndMessage = describe(ex, status);
        return new ResponseEntity<>(ProblemResponse.of(status, errorAndMessage[0], errorAndMessage[1]), headers, status);
    }

    private static String[] describe(Exception ex, HttpStatus status) {
        if (ex instanceof HttpMessageNotReadableException) {
            return new String[] {"malformed_body", "Request body is missing or malformed."};
        }
        if (ex instanceof MethodArgumentTypeMismatchException mismatch) {
            return new String[] {"invalid_parameter", "Parameter '" + mismatch.getName() + "' has an invalid value."};
        }
        if (ex instanceof TypeMismatchException) {
            return new String[] {"invalid_parameter", "A request parameter has an invalid value."};
        }
        if (ex instanceof MissingServletRequestParameterException missing) {
            return new String[] {"missing_parameter",
                    "Required parameter '" + missing.getParameterName() + "' is missing."};
        }
        if (ex instanceof HttpRequestMethodNotSupportedException) {
            return new String[] {"method_not_allowed", "Method not allowed for this resource."};
        }
        if (ex instanceof HttpMediaTypeNotSupportedException) {
            return new String[] {"unsupported_media_type", "Content type not supported; use application/json."};
        }
        if (ex instanceof HttpMediaTypeNotAcceptableException) {
            return new String[] {"not_acceptable", "Only application/json responses are available."};
        }
        if (ex instanceof NoResourceFoundException || ex instanceof NoHandlerFoundException) {
            return new String[] {"not_found", "Resource not found."};
        }
        if (status.is5xxServerError()) {
            return new String[] {"internal_error", "Something went wrong."};
        }
        return new String[] {"bad_request", "The request could not be processed."};
    }
}
