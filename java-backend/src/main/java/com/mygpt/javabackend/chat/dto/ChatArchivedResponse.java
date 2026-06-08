package com.mygpt.javabackend.chat.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 表示会话归档状态响应。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatArchivedResponse {

    private String id;
    private Boolean archived;
}
