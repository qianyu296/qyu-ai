package com.mygpt.javabackend.common.exception;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import jakarta.validation.ConstraintViolationException;
import com.mygpt.javabackend.model.service.ModelGatewayException;
import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.exceptions.PersistenceException;
import org.mybatis.spring.MyBatisSystemException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 统一处理业务异常，对前端返回明确的 detail 信息。
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Map<String, String>> handleBusinessException(BusinessException exception) {
        log.warn("业务异常: {}", exception.getMessage(), exception);
        return buildResponse(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    /**
     * 模型网关异常在 detail 之外额外返回 code，便于前端区分上游鉴权、超时和兼容性问题。
     */
    @ExceptionHandler(ModelGatewayException.class)
    public ResponseEntity<Map<String, Object>> handleModelGatewayException(ModelGatewayException exception) {
        log.warn("模型网关异常: {}", exception.getMessage(), exception);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("detail", exception.getMessage());
        body.put("code", exception.getCode());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    /**
     * 统一处理认证或权限异常，避免直接暴露底层安全实现细节。
     */
    @ExceptionHandler(UnauthorizedException.class)
    public ResponseEntity<Map<String, String>> handleUnauthorizedException(UnauthorizedException exception) {
        log.warn("认证异常: {}", exception.getMessage(), exception);
        return buildResponse(HttpStatus.UNAUTHORIZED, exception.getMessage());
    }

    /**
     * 统一处理已登录但没有操作权限的异常，返回 403 语义更准确。
     */
    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<Map<String, String>> handleForbiddenException(ForbiddenException exception) {
        log.warn("权限异常: {}", exception.getMessage(), exception);
        return buildResponse(HttpStatus.FORBIDDEN, exception.getMessage());
    }

    /**
     * 处理 @Valid 校验失败场景，优先返回首个字段错误，方便前端直接提示。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleMethodArgumentNotValidException(
            MethodArgumentNotValidException exception) {
        log.warn("请求体校验失败: {}", exception.getMessage(), exception);
        List<Map<String, String>> detail = exception.getBindingResult().getFieldErrors().stream()
                .map(fieldError -> buildValidationMessage(fieldError.getField() + " " + fieldError.getDefaultMessage()))
                .collect(Collectors.toList());
        if (detail.isEmpty()) {
            detail = List.of(buildValidationMessage("请求参数校验失败"));
        }
        return buildValidationResponse(HttpStatus.BAD_REQUEST, detail);
    }

    /**
     * 处理表单绑定类参数错误，例如 query 参数类型不匹配或缺失字段绑定失败。
     */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<Map<String, Object>> handleBindException(BindException exception) {
        log.warn("请求参数绑定失败: {}", exception.getMessage(), exception);
        List<Map<String, String>> detail = exception.getBindingResult().getFieldErrors().stream()
                .map(fieldError -> buildValidationMessage(fieldError.getField() + " " + fieldError.getDefaultMessage()))
                .collect(Collectors.toList());
        if (detail.isEmpty()) {
            detail = List.of(buildValidationMessage("请求参数绑定失败"));
        }
        return buildValidationResponse(HttpStatus.BAD_REQUEST, detail);
    }

    /**
     * 处理方法级约束校验异常，例如 @RequestParam 或路径参数上的校验注解失败。
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Map<String, Object>> handleConstraintViolationException(
            ConstraintViolationException exception) {
        log.warn("约束校验失败: {}", exception.getMessage(), exception);
        List<Map<String, String>> detail = exception.getConstraintViolations().stream()
                .map(violation -> buildValidationMessage(violation.getMessage()))
                .collect(Collectors.toList());
        if (detail.isEmpty()) {
            detail = List.of(buildValidationMessage("请求参数校验失败"));
        }
        return buildValidationResponse(HttpStatus.BAD_REQUEST, detail);
    }

    /**
     * 处理缺少必填请求参数的情况，返回更直接的字段级错误说明。
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, Object>> handleMissingServletRequestParameterException(
            MissingServletRequestParameterException exception) {
        log.warn("缺少请求参数: {}", exception.getMessage(), exception);
        return buildValidationResponse(
                HttpStatus.BAD_REQUEST,
                List.of(buildValidationMessage("缺少必填参数: " + exception.getParameterName()))
        );
    }

    /**
     * 处理 JSON 反序列化失败，例如字段类型错误、格式不合法、请求体结构不匹配等。
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleHttpMessageNotReadableException(
            HttpMessageNotReadableException exception) {
        log.warn("请求体无法解析: {}", exception.getMessage(), exception);
        return buildResponse(HttpStatus.BAD_REQUEST, "请求体格式错误: " + rootMessage(exception));
    }

    /**
     * 处理简单类型参数转换失败，例如 page 传了非数字、Boolean 传了非法值等。
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, String>> handleMethodArgumentTypeMismatchException(
            MethodArgumentTypeMismatchException exception) {
        log.warn("参数类型不匹配: {}", exception.getMessage(), exception);
        String requiredType = exception.getRequiredType() == null ? "目标类型" : exception.getRequiredType().getSimpleName();
        return buildResponse(
                HttpStatus.BAD_REQUEST,
                "参数类型错误: " + exception.getName() + " 需要是 " + requiredType
        );
    }

    /**
     * 处理显式抛出的参数异常，通常表示调用方传入了非法值。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleIllegalArgumentException(IllegalArgumentException exception) {
        log.warn("非法参数: {}", exception.getMessage(), exception);
        return buildResponse(HttpStatus.BAD_REQUEST, fallbackMessage(exception, "请求参数不合法"));
    }

    /**
     * 处理状态异常，通常表示服务内部当前状态不满足执行条件。
     */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> handleIllegalStateException(IllegalStateException exception) {
        log.error("服务状态异常: {}", exception.getMessage(), exception);
        return buildResponse(HttpStatus.CONFLICT, fallbackMessage(exception, "当前服务状态不允许此操作"));
    }

    /**
     * 处理 MyBatis 或 JDBC 底层抛出的数据库访问异常。
     * 联调阶段需要把根因说明透出，否则很难判断是缺表、字段不匹配还是 SQL 语法问题。
     */
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<Map<String, String>> handleDataAccessException(DataAccessException exception) {
        log.error("数据库访问异常: {}", exception.getMessage(), exception);
        return buildResponse(HttpStatus.INTERNAL_SERVER_ERROR, "数据库访问异常: " + rootMessage(exception));
    }

    /**
     * 处理 MyBatis Spring 集成层异常，例如 Mapper 映射、TypeHandler、结果集映射失败。
     */
    @ExceptionHandler(MyBatisSystemException.class)
    public ResponseEntity<Map<String, String>> handleMyBatisSystemException(MyBatisSystemException exception) {
        log.error("MyBatis 系统异常: {}", exception.getMessage(), exception);
        return buildResponse(HttpStatus.INTERNAL_SERVER_ERROR, "MyBatis执行异常: " + rootMessage(exception));
    }

    /**
     * 处理 MyBatis 原生持久化异常，例如 SQL 执行失败、参数映射失败等。
     */
    @ExceptionHandler(PersistenceException.class)
    public ResponseEntity<Map<String, String>> handlePersistenceException(PersistenceException exception) {
        log.error("持久化异常: {}", exception.getMessage(), exception);
        return buildResponse(HttpStatus.INTERNAL_SERVER_ERROR, "持久化异常: " + rootMessage(exception));
    }

    /**
     * 兜底处理未预期异常。
     * 与原来只返回“服务器内部错误”相比，这里会尽量附上最底层异常消息，方便联调定位。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleException(Exception exception) {
        log.error("未捕获异常: {}", exception.getMessage(), exception);
        return buildResponse(HttpStatus.INTERNAL_SERVER_ERROR, "服务器内部错误: " + rootMessage(exception));
    }

    private ResponseEntity<Map<String, String>> buildResponse(HttpStatus status, String detail) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("detail", detail);
        return ResponseEntity.status(status).body(body);
    }

    private ResponseEntity<Map<String, Object>> buildValidationResponse(
            HttpStatus status,
            List<Map<String, String>> detail
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("detail", detail);
        return ResponseEntity.status(status).body(body);
    }

    private Map<String, String> buildValidationMessage(String message) {
        Map<String, String> item = new LinkedHashMap<>();
        item.put("msg", message);
        return item;
    }

    /**
     * 提取异常链中最底层且有意义的消息，避免前端只能看到顶层包装异常。
     */
    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }

        String message = current.getMessage();
        if (message == null || message.isBlank()) {
            message = throwable.getMessage();
        }
        if (message == null || message.isBlank()) {
            message = current.getClass().getSimpleName();
        }
        return Objects.requireNonNullElse(message, "未知异常");
    }

    private String fallbackMessage(Exception exception, String fallback) {
        return (exception.getMessage() == null || exception.getMessage().isBlank()) ? fallback : exception.getMessage();
    }
}
