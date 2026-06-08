package com.mygpt.javabackend.model.service;

import com.mygpt.javabackend.common.exception.BusinessException;

/**
 * 表示模型网关层的可分类业务异常。
 * code 用于前端或上层服务区分未配置、鉴权失败、超时和非兼容响应等场景。
 */
public class ModelGatewayException extends BusinessException {

    private final String code;

    public ModelGatewayException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
