package org.example.community.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.example.community.entity.NotifyMessage;

import java.util.List;

@Mapper
public interface NotifyMessageMapper {

    int insert(NotifyMessage message);

    List<NotifyMessage> selectPending(@Param("limit") int limit);

    int markSent(@Param("id") Long id);
}
