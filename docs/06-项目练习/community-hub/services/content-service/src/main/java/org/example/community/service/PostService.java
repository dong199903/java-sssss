package org.example.community.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.community.common.GeoHash;
import org.example.community.content.CrossService;
import org.example.community.dto.CommentDto;
import org.example.community.dto.PostDto;
import org.example.community.entity.Post;
import org.example.community.mapper.PostMapper;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

@Service
public class PostService {

    private final PostMapper postMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;
    private final CrossService crossService;

    public PostService(PostMapper postMapper, StringRedisTemplate stringRedisTemplate,
            RedissonClient redissonClient, ObjectMapper objectMapper, CrossService crossService) {
        this.postMapper = postMapper;
        this.stringRedisTemplate = stringRedisTemplate;
        this.redissonClient = redissonClient;
        this.objectMapper = objectMapper;
        this.crossService = crossService;
    }

    public List<PostDto> getPostList(int communityId, Date lastCreateTime, Long lastId) {
        return toPostDtos(postMapper.selectByCommunityId(communityId, 10, lastCreateTime, lastId));
    }

    public List<PostDto> getNearbyPosts(double latitude, double longitude, Date lastCreateTime, Long lastId) {
        String geohashStart = GeoHash.encode(latitude, longitude, 5);
        String geohashEnd = GeoHash.nextPrefix(geohashStart);
        return toPostDtos(postMapper.selectNearby(geohashStart, geohashEnd, 10, lastCreateTime, lastId));
    }

    public List<PostDto> listByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return toPostDtos(postMapper.selectByIds(ids));
    }

    public boolean exists(Long id) {
        return id != null && postMapper.selectPostById(id) != null;
    }

    @Scheduled(fixedDelay = 5 * 60 * 1000)
    public void cleanViewCache() {
        for (int i = 0; i < 200; i++) {
            String postId = stringRedisTemplate.opsForSet().pop("post:view:dirty");
            if (postId == null) {
                return;
            }
            Long delta = takeViewCount(postId);
            if (delta == null || delta <= 0) {
                continue;
            }
            try {
                if (postMapper.increaseViewCount(Long.valueOf(postId), delta) <= 0) {
                    continue;
                }
            } catch (RuntimeException ex) {
                stringRedisTemplate.opsForValue().increment("post:view:" + postId, delta);
                stringRedisTemplate.opsForSet().add("post:view:dirty", postId);
                continue;
            }
            if (Boolean.TRUE.equals(stringRedisTemplate.hasKey("post:view:" + postId))) {
                stringRedisTemplate.opsForSet().add("post:view:dirty", postId);
            }
        }
    }

    public PostDto getPost(Long id) {
        PostDto cached = readDetailCache(id);
        stringRedisTemplate.opsForValue().increment("post:view:" + id);
        stringRedisTemplate.opsForSet().add("post:view:dirty", String.valueOf(id));
        if (cached != null) {
            return cached;
        }
        if (nullMarked(id)) {
            return null;
        }
        RLock lock = redissonClient.getLock("lock:post:" + id);
        boolean locked = false;
        try {
            locked = lock.tryLock(0, 10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        if (locked) {
            try {
                cached = readDetailCache(id);
                if (cached != null) {
                    return cached;
                }
                if (nullMarked(id)) {
                    return null;
                }
                return loadPost(id, true);
            } finally {
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            }
        }
        for (int i = 0; i < 3; i++) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
            cached = readDetailCache(id);
            if (cached != null) {
                return cached;
            }
            if (nullMarked(id)) {
                return null;
            }
        }
        return loadPost(id, false);
    }

    @Transactional
    public int postArticle(Long userId, PostDto postDto) {
        if (postDto.getLatitude() == null || postDto.getLongitude() == null) {
            return 0;
        }
        Post post = new Post();
        post.setCommunityId(postDto.getCommunityId());
        post.setAuthorId(userId);
        post.setTitle(postDto.getTitle());
        post.setContent(postDto.getContent());
        post.setId(IdWorker.getId());
        post.setLatitude(postDto.getLatitude());
        post.setLongitude(postDto.getLongitude());
        post.setGeohash(GeoHash.encode(postDto.getLatitude().doubleValue(), postDto.getLongitude().doubleValue(), 6));
        post.setCreateTime(new Date());
        post.setUpdateTime(new Date());
        if (postMapper.insert(post) <= 0) {
            return 0;
        }
        deleteListCache(post.getCommunityId());
        return 1;
    }

    @Transactional
    public int updatePost(Long userId, Long id, PostDto postDto) {
        if (postDto.getTitle() == null || postDto.getTitle().isEmpty()
                || postDto.getContent() == null || postDto.getContent().isEmpty()) {
            return 3;
        }
        Post post = postMapper.selectPostById(id);
        if (post == null) {
            return 0;
        }
        if (!userId.equals(post.getAuthorId())) {
            return 2;
        }
        int updateResult = postMapper.updatePost(id, userId, postDto.getTitle(), postDto.getContent()) > 0 ? 1 : 0;
        if (updateResult > 0) {
            deletePostCache(id);
            deleteListCache(post.getCommunityId());
        }
        return updateResult;
    }

    @Transactional
    public int deletePost(Long userId, Long id) {
        Post post = postMapper.selectPostById(id);
        if (post == null) {
            return 0;
        }
        boolean author = userId.equals(post.getAuthorId());
        if (!author && !crossService.isAdmin(userId)) {
            return 2;
        }
        if (postMapper.deletePost(id) <= 0) {
            return 0;
        }
        if (!author) {
            crossService.recordAdminDelete(userId, id, post.getTitle());
        }
        deletePostCache(id);
        deleteListCache(post.getCommunityId());
        return 1;
    }

    @Transactional
    public int addComment(Long userId, Long id, String content) {
        if (content == null || content.isBlank()) {
            return 3;
        }
        if (content.length() > 1000) {
            return 4;
        }
        Post post = postMapper.selectPostById(id);
        if (post == null) {
            return 2;
        }
        long commentId = IdWorker.getId();
        postMapper.insertComment(commentId, id, userId, content.trim());
        if (postMapper.increaseCommentCount(id) <= 0) {
            throw new IllegalStateException("评论计数更新失败");
        }
        deletePostCache(id);
        deleteListCache(post.getCommunityId());
        afterCommit(() -> crossService.afterComment(commentId, id, post.getAuthorId(), userId));
        return 1;
    }

    public List<CommentDto> getComments(Long id, Date lastCreateTime, Long lastId) {
        if (postMapper.selectPostById(id) == null) {
            return null;
        }
        List<CommentDto> comments = postMapper.selectComments(id, 20, lastCreateTime, lastId);
        crossService.fillCommentNicknames(comments);
        return comments;
    }

    @Transactional
    public void changeLikeCount(Long postId, int delta) {
        if (postMapper.changeLikeCount(postId, delta) > 0) {
            deletePostCache(postId);
        }
    }

    @Transactional
    public void changeFavoriteCount(Long postId, int delta) {
        if (postMapper.changeFavoriteCount(postId, delta) > 0) {
            deletePostCache(postId);
        }
    }

    private Long takeViewCount(String postId) {
        DefaultRedisScript<String> script = new DefaultRedisScript<>();
        script.setScriptText("local v = redis.call('GET', KEYS[1]) if not v then return nil end redis.call('DEL', KEYS[1]) return v");
        script.setResultType(String.class);
        String value = stringRedisTemplate.execute(script, List.of("post:view:" + postId));
        if (value == null || value.isEmpty()) {
            return null;
        }
        return Long.valueOf(value);
    }

    private PostDto readDetailCache(Long id) {
        String cacheValue = stringRedisTemplate.opsForValue().get("post:" + id);
        if (cacheValue == null) {
            return null;
        }
        try {
            return objectMapper.readValue(cacheValue, PostDto.class);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private boolean nullMarked(Long id) {
        return stringRedisTemplate.opsForValue().get("post:null:" + id) != null;
    }

    private PostDto loadPost(Long id, boolean writeCache) {
        stringRedisTemplate.opsForValue().increment("stat:detail:db");
        Post post = postMapper.selectPostById(id);
        if (post == null) {
            if (writeCache) {
                stringRedisTemplate.opsForValue().set("post:null:" + id, "1", 60, TimeUnit.SECONDS);
            }
            return null;
        }
        PostDto postDto = toPostDto(post);
        crossService.fillPostNicknames(List.of(postDto));
        if (writeCache) {
            try {
                long ttlSeconds = TimeUnit.MINUTES.toSeconds(30) + ThreadLocalRandom.current().nextInt(301);
                stringRedisTemplate.opsForValue().set("post:" + id, objectMapper.writeValueAsString(postDto), ttlSeconds,
                        TimeUnit.SECONDS);
            } catch (JsonProcessingException ex) {
                System.err.println("缓存更新失败: " + ex.getMessage());
            }
        }
        return postDto;
    }

    public void deleteListCache(Long communityId) {
        if (communityId == null) {
            return;
        }
        ScanOptions options = ScanOptions.scanOptions().match("post:list:" + communityId + ":*").count(100).build();
        Cursor<String> cursor = stringRedisTemplate.scan(options);
        try {
            while (cursor.hasNext()) {
                stringRedisTemplate.delete(cursor.next());
            }
        } finally {
            cursor.close();
        }
    }

    public void deletePostCache(Long id) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            deleteDetailKey(id);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                deleteDetailKey(id);
            }
        });
    }

    private void deleteDetailKey(Long id) {
        try {
            stringRedisTemplate.delete("post:" + id);
        } catch (Exception ex) {
            System.err.println("删除帖子缓存失败: " + ex.getMessage());
        }
    }

    private void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    action.run();
                } catch (Exception ex) {
                    System.err.println(ex.getMessage());
                }
            }
        });
    }

    private List<PostDto> toPostDtos(List<Post> posts) {
        List<PostDto> postDtos = new ArrayList<>();
        if (posts == null) {
            return postDtos;
        }
        for (Post post : posts) {
            postDtos.add(toPostDto(post));
        }
        crossService.fillPostNicknames(postDtos);
        return postDtos;
    }

    private PostDto toPostDto(Post post) {
        PostDto postDto = new PostDto();
        postDto.setId(post.getId());
        postDto.setCommunityId(post.getCommunityId());
        postDto.setUserId(post.getAuthorId());
        postDto.setTitle(post.getTitle());
        postDto.setContent(post.getContent());
        postDto.setCreateTime(post.getCreateTime());
        postDto.setUpdateTime(post.getUpdateTime());
        postDto.setLatitude(post.getLatitude());
        postDto.setLongitude(post.getLongitude());
        postDto.setViewCount(post.getViewCount());
        postDto.setLikeCount(post.getLikeCount());
        postDto.setCommentCount(post.getCommentCount());
        postDto.setFavoriteCount(post.getFavoriteCount());
        return postDto;
    }
}
