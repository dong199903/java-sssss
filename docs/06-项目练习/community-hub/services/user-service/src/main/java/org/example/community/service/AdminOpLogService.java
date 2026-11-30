package org.example.community.service;

import org.example.community.entity.AdminOpLog;
import org.example.community.mapper.AdminOpLogMapper;
import org.springframework.stereotype.Service;

@Service
public class AdminOpLogService {

    private final AdminOpLogMapper adminOpLogMapper;

    public AdminOpLogService(AdminOpLogMapper adminOpLogMapper) {
        this.adminOpLogMapper = adminOpLogMapper;
    }

    public void recordPostDelete(Long operatorId, Long postId, String title) {
        AdminOpLog log = new AdminOpLog();
        log.setOperatorId(operatorId);
        log.setAction("DELETE_POST");
        log.setTargetType("post");
        log.setTargetId(postId);
        String detail = "删除帖子：" + (title == null ? "" : title);
        log.setDetail(detail.length() <= 500 ? detail : detail.substring(0, 500));
        adminOpLogMapper.insert(log);
    }
}
