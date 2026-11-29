package org.example.community.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

@Data
@TableName("post")
public class Post {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long communityId;
    private Long authorId;
    private String title;
    private String content;
    private BigDecimal latitude;
    private BigDecimal longitude;
    private String geohash;
    private Long viewCount;
    private Integer likeCount;
    private Integer commentCount;
    private Integer favoriteCount;
    @TableField(exist = false)
    private String nickname;
    private Long userId;
    private Date createTime;
    private Date updateTime;
}
