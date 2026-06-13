package com.mygpt.javabackend.chat.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示删除会话后的简单成功响应。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChatDeleteResponse {

    private boolean success;

    public static ChatDeleteResponse success() {
        return new ChatDeleteResponse(true);
    }
}
