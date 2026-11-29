package org.example.community.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import org.example.community.config.RabbitNotifyConfig;
import org.example.community.dto.NotifyDto;
import org.example.community.entity.NotifyMessage;
import org.example.community.mapper.NotifyMessageMapper;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class NotifyMessageService {

    private static final int BATCH_SIZE = 100;

    private final NotifyMessageMapper notifyMessageMapper;
    private final RabbitTemplate rabbitTemplate;

    public NotifyMessageService(NotifyMessageMapper notifyMessageMapper, RabbitTemplate rabbitTemplate) {
        this.notifyMessageMapper = notifyMessageMapper;
        this.rabbitTemplate = rabbitTemplate;
    }

    public void saveLikeMessage(Long likeId, Long receiverId) {
        NotifyMessage message = new NotifyMessage();
        message.setId(IdWorker.getId());
        message.setEventType("LIKE");
        message.setRoutingKey("notify.like");
        message.setBizId(likeId);
        message.setReceiverId(receiverId);
        message.setContent("有人赞了你的帖子");
        notifyMessageMapper.insert(message);
    }

    /** 每 5 秒扫一次待发送记录，发出去后再把状态改成 1。失败则保持 0，下次继续扫。 */
    @Scheduled(fixedDelay = 5000)
    public void dispatchPending() {
        List<NotifyMessage> pending = notifyMessageMapper.selectPending(BATCH_SIZE);
        for (NotifyMessage message : pending) {
            try {
                NotifyDto notifyDto = new NotifyDto();
                notifyDto.setEventId(String.valueOf(message.getId()));
                notifyDto.setEventType(message.getEventType());
                notifyDto.setBizId(message.getBizId());
                notifyDto.setReceiverId(message.getReceiverId());
                notifyDto.setContent(message.getContent());
                rabbitTemplate.convertAndSend(RabbitNotifyConfig.TOPIC_EXCHANGE, message.getRoutingKey(), notifyDto);
                notifyMessageMapper.markSent(message.getId());
            } catch (Exception ex) {
                System.err.println("发送点赞消息失败: " + ex.getMessage());
            }
        }
    }
}
