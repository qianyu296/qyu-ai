package com.mygpt.javabackend.chat.dto;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import lombok.Data;

/**
 * 表示更新会话请求。
 * 当前前端既会传完整 chat，也会直接传 title、tags 等局部字段，因此这里按动态结构接收。
 */
@Data
public class UpdateChatRequest {

    private final Map<String, Object> payload = new java.util.LinkedHashMap<>();

    @JsonAnySetter
    public void put(String key, Object value) {
        payload.put(key, value);
    }
}
