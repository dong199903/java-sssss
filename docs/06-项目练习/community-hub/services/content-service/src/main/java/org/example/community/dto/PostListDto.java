package org.example.community.dto;

import lombok.Data;

import java.util.Date;
import java.util.List;

@Data
public class PostListDto {

    private List<PostDto> postList;
    private Long lastId;
    private Date lastCreateTime;
}
