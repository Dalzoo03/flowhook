package dev.flowhook.api;

import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler(ApiProblem.class)
    ResponseEntity<?> problem(ApiProblem error) { return ResponseEntity.status(error.status()).body(body(error.code(),error.getMessage())); }
    @ExceptionHandler({MethodArgumentNotValidException.class,HttpMessageNotReadableException.class,org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,org.springframework.web.bind.MissingRequestHeaderException.class})
    ResponseEntity<?> invalid(Exception error) { return ResponseEntity.badRequest().body(body("INVALID_REQUEST","입력 형식을 확인하세요.")); }
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> status(ResponseStatusException error) { return ResponseEntity.status(error.getStatusCode()).body(body(error.getStatusCode().value()==404?"NOT_FOUND":"REQUEST_REJECTED",error.getReason()==null?"요청을 처리할 수 없습니다.":error.getReason())); }
    @ExceptionHandler({DataAccessException.class,org.springframework.transaction.TransactionException.class})
    ResponseEntity<?> storage(Exception error) { return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body("STORAGE_UNAVAILABLE","저장소를 사용할 수 없습니다. 잠시 후 다시 시도하세요.")); }
    public static Map<String,String> body(String code,String message) { return Map.of("code",code,"message",message,"traceId",UUID.randomUUID().toString()); }
}
