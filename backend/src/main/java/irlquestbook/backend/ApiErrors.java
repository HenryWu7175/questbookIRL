package irlquestbook.backend;

import irlquestbook.shared.PageApi.ErrorBody;

import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Keep database details, credentials and submitted content out of client errors. */
@RestControllerAdvice
class ApiErrors {
    static final class Rejection extends RuntimeException {
        final HttpStatus status;
        final String code;

        Rejection(HttpStatus status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    static Rejection invalid(String message) {
        return new Rejection(HttpStatus.BAD_REQUEST, "INVALID_INPUT", message);
    }

    static Rejection missing() {
        return new Rejection(HttpStatus.NOT_FOUND, "NOT_FOUND", "Page or quest not found.");
    }

    static Rejection stale() {
        return new Rejection(
                HttpStatus.CONFLICT, "STALE_REVISION", "Reload the page before retrying.");
    }

    @ExceptionHandler(Rejection.class)
    ResponseEntity<ErrorBody> reject(Rejection error) {
        return ResponseEntity.status(error.status)
                .body(new ErrorBody(error.code, error.getMessage()));
    }

    @ExceptionHandler({
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class
    })
    ResponseEntity<ErrorBody> malformed() {
        return reject(invalid("Check the JSON fields and identifiers."));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ErrorBody> unknown() {
        return reject(missing());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ErrorBody> method() {
        return reject(
                new Rejection(
                        HttpStatus.METHOD_NOT_ALLOWED,
                        "METHOD_NOT_ALLOWED",
                        "Unsupported method."));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ErrorBody> media() {
        return reject(
                new Rejection(
                        HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                        "UNSUPPORTED_MEDIA_TYPE",
                        "Use application/json."));
    }

    @ExceptionHandler({
        DataAccessException.class,
        org.springframework.transaction.TransactionException.class
    })
    ResponseEntity<ErrorBody> storage() {
        return reject(
                new Rejection(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "STORAGE_UNAVAILABLE",
                        "Database request failed."));
    }
}
