package org.example.community.content;

import org.example.community.dto.CommentDto;
import org.example.community.dto.PostDto;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 只放必须问别的服务才能做完的事。本库读写不要写在这里。
 */
@Component
public class CrossService {

    public boolean isAdmin(Long userId) {
      
        throw new UnsupportedOperationException("问 user-service：这个用户是不是管理员");
    }

    public void recordAdminDelete(Long operatorId, Long postId, String title) {
        throw new UnsupportedOperationException("把删除日志写到 user-service 的 admin_op_log");
    }

    public void fillPostNicknames(List<PostDto> posts) {
    }

    public void fillCommentNicknames(List<CommentDto> comments) {
    }

    public void afterComment(Long commentId, Long postId, Long authorId, Long commenterId) {
    }
}
