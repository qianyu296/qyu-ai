package com.mygpt.javabackend.common.exception;

/**
 * 表示业务层可预期异常，通常用于参数校验、状态校验或流程限制失败场景。
 */
public class BusinessException extends RuntimeException {

    public BusinessException(String message) {
        super(message);
    }
}
