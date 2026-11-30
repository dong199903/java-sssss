package org.example.community.web;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.example.community.dto.AdminDeleteRequest;
import org.example.community.dto.UserProfile;
import org.example.community.entity.User;
import org.example.community.mapper.UserMapper;
import org.example.community.service.AdminOpLogService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/internal")
public class InternalUserController {

    private final UserMapper userMapper;
    private final AdminOpLogService adminOpLogService;

    public InternalUserController(UserMapper userMapper, AdminOpLogService adminOpLogService) {
        this.userMapper = userMapper;
        this.adminOpLogService = adminOpLogService;
    }

    @GetMapping("/users")
    public List<UserProfile> listByIds(@RequestParam("ids") List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<User> users = userMapper.selectList(new QueryWrapper<User>().in("id", ids));
        List<UserProfile> profiles = new ArrayList<>();
        for (User user : users) {
            UserProfile profile = new UserProfile();
            profile.setId(user.getId());
            profile.setNickname(user.getNickname());
            profile.setRole(user.getRole());
            profiles.add(profile);
        }
        return profiles;
    }

    @PostMapping("/admin-op-logs")
    public void recordPostDelete(@RequestBody AdminDeleteRequest request) {
        adminOpLogService.recordPostDelete(request.getOperatorId(), request.getPostId(), request.getTitle());
    }
}
