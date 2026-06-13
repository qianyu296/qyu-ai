package com.mygpt.javabackend.common.api;

import lombok.Getter;

/**
 * 统一成功响应包装对象，对应 API 设计文档中的 code / message / data 结构。
 */
@Getter
public class ApiResponse<T> {

    private final int code;
    private final String message;
    private final T data;

    public ApiResponse(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    /**
     * 返回默认成功响应，message 固定为 success。
     */
    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(0, "success", data);
    }

    /**
     * 返回自定义成功提示，适合新增、更新、删除等需要附带业务提示语的场景。
     */
    public static <T> ApiResponse<T> success(String message, T data) {
        return new ApiResponse<>(0, message, data);
    }

    /**
     * 返回不带业务数据的成功结果，适合仅确认操作完成的接口。
     */
    public static ApiResponse<Void> success() {
        return new ApiResponse<>(0, "success", null);
    }

}
