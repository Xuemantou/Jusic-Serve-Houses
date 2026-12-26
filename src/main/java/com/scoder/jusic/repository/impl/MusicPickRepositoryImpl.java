package com.scoder.jusic.repository.impl;

import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.repository.MusicPickRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;

import java.util.Collections;
import java.util.List;

/**
 * @author H
 */
@Repository
public class MusicPickRepositoryImpl implements MusicPickRepository {

    @Autowired
    private JusicProperties.RedisKeys redisKeys;
    @Autowired
    private RedisTemplate redisTemplate;

    @Override
    public Boolean destroy(String houseId) {
        return redisTemplate.delete(redisKeys.getPickList()+houseId);
//        redisTemplate.opsForList()
//                .trim(redisKeys.getPickList()+houseId, 1, 0);
    }

    @Override
    public Long leftPush(Music pick,String houseId) {
        return redisTemplate.opsForList()
                .leftPush(redisKeys.getPickList()+houseId, pick);
    }

    @Override
    public Long leftPushAll(String houseId,Object... value) {
        return redisTemplate.opsForList()
                .leftPushAll(redisKeys.getPickList()+houseId, value);
    }

    @Override
    public Long rightPushAll(String houseId,Object... value) {
        return redisTemplate.opsForList()
                .rightPushAll(redisKeys.getPickList()+houseId, value);
    }

    @Override
    public Long size(String houseId) {
        return redisTemplate.opsForList()
                .size(redisKeys.getPickList()+houseId);
    }

    /**
     * clear the pick list.
     */
    @Override
    public void reset(String houseId) {
        redisTemplate.opsForList()
                .trim(redisKeys.getPickList()+houseId, 1, 0);
    }

    /**
     * get all pick music.
     *
     * @return LinkedList
     */
    @Override
    public List<Music> getPickMusicList(String houseId) {
        return (List<Music>) redisTemplate.opsForList().range(redisKeys.getPickList() + houseId, 0, -1);
    }

    // 在一次 Redis 操作内替换，避免 reset 与批量写入之间出现空窗。
    private static final DefaultRedisScript<Long> REPLACE = new DefaultRedisScript<>(
            "redis.call('DEL', KEYS[1]); " +
            "for i=1,#ARGV do redis.call('RPUSH', KEYS[1], ARGV[i]) end; return #ARGV", Long.class);

    @Override
    public Long replace(String houseId, List<Music> tracks) {
        return (Long) redisTemplate.execute(REPLACE,
                Collections.singletonList(redisKeys.getPickList() + houseId), tracks.toArray());
    }
}
