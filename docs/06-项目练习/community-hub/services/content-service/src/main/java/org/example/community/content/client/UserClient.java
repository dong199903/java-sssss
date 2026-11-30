package org.example.community.content.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

@FeignClient(name = "user-service")
public interface UserClient {

    @GetMapping("/internal/users")
    List<UserProfile> listByIds(@RequestParam("ids") List<Long> ids);

    @PostMapping("/internal/admin-op-logs")
    void recordPostDelete(@RequestBody AdminDeleteRequest request);
}
