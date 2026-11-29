package org.example.community.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.example.community.common.ApiResponse;
import org.example.community.dto.CommentDto;
import org.example.community.dto.PostDto;
import org.example.community.dto.PostListDto;
import org.example.community.service.PostService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Date;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/posts")
public class PostController {

    private final PostService postService;

    public PostController(PostService postService) {
        this.postService = postService;
    }

    @GetMapping("/list")
    public ApiResponse<PostListDto> getPostList(HttpServletRequest request, @RequestParam Map<String, String> params) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return ApiResponse.error(null, "未登录");
        }
        String lastTimeText = params.get("lastCreateTime");
        String lastIdText = params.get("lastId");
        Date lastCreateTime = (lastTimeText == null || lastTimeText.isEmpty()) ? null : new Date(Long.parseLong(lastTimeText));
        Long cursorId = (lastIdText == null || lastIdText.isEmpty()) ? null : Long.parseLong(lastIdText);
        List<PostDto> postList = postService.getPostList(Integer.parseInt(params.get("communityId")), lastCreateTime, cursorId);
        PostListDto postListDto = new PostListDto();
        if (postList.isEmpty()) {
            postListDto.setPostList(List.of());
            return ApiResponse.ok(postListDto);
        }
        postListDto.setPostList(postList);
        postListDto.setLastId(postList.get(postList.size() - 1).getId());
        postListDto.setLastCreateTime(postList.get(postList.size() - 1).getCreateTime());
        return ApiResponse.ok(postListDto);
    }

    @GetMapping("/nearby")
    public ApiResponse<PostListDto> getNearbyPosts(@RequestParam Map<String, String> params) {
        String latText = params.get("latitude");
        String lngText = params.get("longitude");
        if (latText == null || latText.isEmpty() || lngText == null || lngText.isEmpty()) {
            return ApiResponse.error(null, "经纬度不能为空");
        }
        String lastTimeText = params.get("lastCreateTime");
        String lastIdText = params.get("lastId");
        Date lastCreateTime = (lastTimeText == null || lastTimeText.isEmpty()) ? null : new Date(Long.parseLong(lastTimeText));
        Long cursorId = (lastIdText == null || lastIdText.isEmpty()) ? null : Long.parseLong(lastIdText);
        List<PostDto> postList = postService.getNearbyPosts(Double.parseDouble(latText), Double.parseDouble(lngText),
                lastCreateTime, cursorId);
        PostListDto postListDto = new PostListDto();
        postListDto.setPostList(postList);
        if (!postList.isEmpty()) {
            postListDto.setLastId(postList.get(postList.size() - 1).getId());
            postListDto.setLastCreateTime(postList.get(postList.size() - 1).getCreateTime());
        }
        return ApiResponse.ok(postListDto);
    }

    @GetMapping("/{id}")
    public ApiResponse<PostDto> getPost(@PathVariable Long id) {
        PostDto post = postService.getPost(id);
        if (post == null) {
            return ApiResponse.error(null, "帖子不存在");
        }
        return ApiResponse.ok(post);
    }

    @PostMapping("/post")
    public ApiResponse<String> postArticle(HttpServletRequest request, @RequestBody PostDto postDto) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return ApiResponse.error("未登录");
        }
        int result = postService.postArticle(userId, postDto);
        if (result > 0) {
            return ApiResponse.ok("success");
        }
        return ApiResponse.error("发帖失败");
    }

    @PutMapping("/{id}")
    public ApiResponse<String> updatePost(@PathVariable Long id, @RequestBody PostDto postDto,
            HttpServletRequest request, HttpServletResponse response) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return ApiResponse.error("未登录");
        }
        int result = postService.updatePost(userId, id, postDto);
        if (result == 1) {
            return ApiResponse.ok("success");
        }
        if (result == 2) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return new ApiResponse<>(403, "无权修改", null);
        }
        if (result == 3) {
            return ApiResponse.error("标题和正文不能为空");
        }
        return ApiResponse.error("帖子不存在");
    }

    @DeleteMapping("/{id}")
    public ApiResponse<String> deletePost(@PathVariable Long id, HttpServletRequest request,
            HttpServletResponse response) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return ApiResponse.error("未登录");
        }
        int result = postService.deletePost(userId, id);
        if (result == 1) {
            return ApiResponse.ok("success");
        }
        if (result == 2) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return new ApiResponse<>(403, "无权删除", null);
        }
        return ApiResponse.error("帖子不存在");
    }

    @GetMapping("/{id}/comments")
    public ApiResponse<List<CommentDto>> getComments(@PathVariable Long id, HttpServletRequest request,
            @RequestParam Map<String, String> params) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return ApiResponse.error(null, "未登录");
        }
        String lastTimeText = params.get("lastCreateTime");
        String lastIdText = params.get("lastId");
        Date lastCreateTime = (lastTimeText == null || lastTimeText.isEmpty()) ? null : new Date(Long.parseLong(lastTimeText));
        Long cursorId = (lastIdText == null || lastIdText.isEmpty()) ? null : Long.parseLong(lastIdText);
        List<CommentDto> comments = postService.getComments(id, lastCreateTime, cursorId);
        if (comments == null) {
            return ApiResponse.error(null, "帖子不存在");
        }
        return ApiResponse.ok(comments);
    }

    @PostMapping("/{id}/comments")
    public ApiResponse<String> addComment(@PathVariable Long id, @RequestBody CommentDto commentDto,
            HttpServletRequest request) {
        Long userId = (Long) request.getAttribute("userId");
        if (userId == null) {
            return ApiResponse.error("未登录");
        }
        try {
            int result = postService.addComment(userId, id, commentDto.getContent());
            if (result == 1) {
                return ApiResponse.ok("success");
            }
            if (result == 2) {
                return ApiResponse.error("帖子不存在");
            }
            if (result == 3) {
                return ApiResponse.error("评论内容不能为空");
            }
            if (result == 4) {
                return ApiResponse.error("评论过长");
            }
            return ApiResponse.error("评论失败");
        } catch (IllegalStateException ex) {
            return ApiResponse.error("评论失败");
        }
    }
}
