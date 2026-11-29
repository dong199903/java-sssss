package org.example.community.entity;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class NotifyMessage {

    private Long id;
    private String eventType;
    private String routingKey;
    private Long bizId;
    private Long receiverId;
    private String content;
    /** 0 待发送，1 已发送 */
    private Integer status;
    private LocalDateTime createdAt;
}
