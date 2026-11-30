package org.example.community.content.client;

import lombok.Data;

@Data
public class AdminDeleteRequest {

    private Long operatorId;
    private Long postId;
    private String title;
}
