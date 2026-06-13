package com.mygpt.javabackend.chat.entity;

import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 持久化单条 SSE JSON 事件，供断线后按 seq 回放。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatStreamEventRecord {

    private String id;
    private String streamId;
    private Integer seq;
    private Map<String, Object> eventJson;
    private String contentDelta;
    private Long createdAt;
}
