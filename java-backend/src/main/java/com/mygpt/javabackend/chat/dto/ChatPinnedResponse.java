package com.mygpt.javabackend.chat.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示会话置顶状态响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatPinnedResponse {

    private String id;
    private Boolean pinned;
}
