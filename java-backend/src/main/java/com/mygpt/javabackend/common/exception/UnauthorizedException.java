package com.mygpt.javabackend.common.exception;

/**
 * 表示当前请求未通过认证或无权访问目标资源。
 */
public class UnauthorizedException extends RuntimeException {

    public UnauthorizedException(String message) {
        super(message);
    }
}
