package org.example.community.content;

import org.example.community.dto.PostDto;
import org.example.community.service.PostService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/internal/posts")
public class PostExistController {
    
    private final PostService postService;

    public PostExistController(PostService postService) {
        this.postService = postService;
    }

    @GetMapping("/{id}/exists")
    public boolean exists(@PathVariable("id") Long id) {
        return postService.exists(id);
    }

    @GetMapping
    public List<PostDto> listByIds(@RequestParam("ids") List<Long> ids) {
        return postService.listByIds(ids);
    }
}
