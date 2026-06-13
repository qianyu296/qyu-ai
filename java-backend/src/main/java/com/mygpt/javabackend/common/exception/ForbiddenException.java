package com.mygpt.javabackend.common.exception;

/**
 * 表示当前用户已登录，但没有执行当前操作所需权限。
 */
public class ForbiddenException extends RuntimeException {

    public ForbiddenException(String message) {
        super(message);
    }
}
