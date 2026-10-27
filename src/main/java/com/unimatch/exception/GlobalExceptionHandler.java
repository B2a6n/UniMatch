package com.unimatch.exception;

/**
 * Resumen: Manejador global de errores de la API REST.
 *
 * Convierte cualquier excepción en una respuesta JSON uniforme {"message": "..."}
 * para que el frontend (API.request) siempre pueda mostrar un mensaje claro.
 * Los errores inesperados se registran en el log y se responden con un mensaje genérico
 * para no filtrar detalles internos.
 */
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import java.util.Map;
import java.util.NoSuchElementException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, String>> handleApi(ApiException e) {
        return body(e.getStatus(), e.getMessage());
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, String>> handleMissingHeader(MissingRequestHeaderException e) {
        return body(HttpStatus.UNAUTHORIZED, "Sesión no válida. Inicia sesión de nuevo.");
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<Map<String, String>> handleNotFound(NoSuchElementException e) {
        return body(HttpStatus.NOT_FOUND, "Recurso no encontrado");
    }

    @ExceptionHandler({ HttpMessageNotReadableException.class, MissingServletRequestParameterException.class,
            MethodArgumentTypeMismatchException.class, IllegalArgumentException.class, ClassCastException.class })
    public ResponseEntity<Map<String, String>> handleBadInput(Exception e) {
        return body(HttpStatus.BAD_REQUEST, "Datos de la petición inválidos");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleUnexpected(Exception e) {
        log.error("Error no controlado en la API", e);
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "Error interno del servidor. Intenta de nuevo más tarde.");
    }

    private ResponseEntity<Map<String, String>> body(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message));
    }
}
