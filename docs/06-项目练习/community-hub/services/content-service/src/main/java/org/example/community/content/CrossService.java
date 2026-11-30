package org.example.community.content;

import org.example.community.content.client.AdminDeleteRequest;
import org.example.community.content.client.UserClient;
import org.example.community.content.client.UserProfile;
import org.example.community.dto.CommentDto;
import org.example.community.dto.PostDto;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 只放必须问别的服务才能做完的事。本库读写不要写在这里。
 */
@Component
public class CrossService {

    private static final int ADMIN_ROLE = 1;

    private final UserClient userClient;

    public CrossService(UserClient userClient) {
        this.userClient = userClient;
    }

    public boolean isAdmin(Long userId) {
        if (userId == null) {
            return false;
        }
        List<UserProfile> users = userClient.listByIds(List.of(userId));
        if (users == null || users.isEmpty()) {
            return false;
        }
        return Integer.valueOf(ADMIN_ROLE).equals(users.get(0).getRole());
    }

    public void recordAdminDelete(Long operatorId, Long postId, String title) {
        AdminDeleteRequest request = new AdminDeleteRequest();
        request.setOperatorId(operatorId);
        request.setPostId(postId);
        request.setTitle(title);
        userClient.recordPostDelete(request);
    }

    public void fillPostNicknames(List<PostDto> posts) {
        if (posts == null || posts.isEmpty()) {
            return;
        }
        List<Long> ids = posts.stream().map(PostDto::getUserId).distinct().toList();
        Map<Long, String> nicknames = nicknames(ids);
        for (PostDto post : posts) {
            post.setNickname(nicknames.get(post.getUserId()));
        }
    }

    public void fillCommentNicknames(List<CommentDto> comments) {
        if (comments == null || comments.isEmpty()) {
            return;
        }
        List<Long> ids = comments.stream().map(CommentDto::getUserId).distinct().toList();
        Map<Long, String> nicknames = nicknames(ids);
        for (CommentDto comment : comments) {
            comment.setNickname(nicknames.get(comment.getUserId()));
        }
    }

    public void afterComment(Long commentId, Long postId, Long authorId, Long commenterId) {
    }

    private Map<Long, String> nicknames(List<Long> ids) {
        List<Long> userIds = ids.stream().filter(id -> id != null).distinct().toList();
        Map<Long, String> nicknames = new HashMap<>();
        if (userIds.isEmpty()) {
            return nicknames;
        }
        List<UserProfile> users = userClient.listByIds(userIds);
        if (users == null) {
            return nicknames;
        }
        for (UserProfile user : users) {
            nicknames.put(user.getId(), user.getNickname());
        }
        return nicknames;
    }
}
