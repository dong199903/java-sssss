package org.example.community.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.example.community.dto.CommentDto;
import org.example.community.entity.Post;

import java.util.Date;
import java.util.List;

@Mapper
public interface PostMapper extends BaseMapper<Post> {

    int insert(Post post);

    List<Post> selectByCommunityId(@Param("communityId") int communityId, @Param("pageSize") int pageSize,
            @Param("lastCreateTime") Date lastCreateTime, @Param("lastId") Long lastId);

    List<Post> selectNearby(@Param("geohashStart") String geohashStart, @Param("geohashEnd") String geohashEnd,
            @Param("pageSize") int pageSize, @Param("lastCreateTime") Date lastCreateTime, @Param("lastId") Long lastId);

    Post selectPostById(@Param("id") Long id);

    int updatePost(@Param("id") Long id, @Param("authorId") Long authorId,
            @Param("title") String title, @Param("content") String content);

    int deletePost(@Param("id") Long id);

    int insertComment(@Param("id") Long id, @Param("postId") Long postId,
            @Param("authorId") Long authorId, @Param("content") String content);

    int increaseCommentCount(@Param("id") Long id);

    int increaseViewCount(@Param("id") Long id, @Param("delta") long delta);

    int changeLikeCount(@Param("id") Long id, @Param("delta") int delta);

    int changeFavoriteCount(@Param("id") Long id, @Param("delta") int delta);

    List<CommentDto> selectComments(@Param("postId") Long postId, @Param("pageSize") int pageSize,
            @Param("lastCreateTime") Date lastCreateTime, @Param("lastId") Long lastId);

    List<Post> selectByIds(@Param("ids") List<Long> ids);
}
