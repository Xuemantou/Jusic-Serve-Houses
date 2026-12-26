package com.scoder.jusic.repository.impl;

import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.repository.MusicPlayingRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;

import java.util.Arrays;

/**
 * @author H
 */
@Repository
public class MusicPlayingRepositoryImpl implements MusicPlayingRepository {

    @Autowired
    private JusicProperties.RedisKeys redisKeys;
    @Autowired
    private RedisTemplate redisTemplate;

    @Override
    public Boolean destroy(String houseId) {
//        redisTemplate.opsForList().trim(redisKeys.getPlayingList()+houseId, 1, 0);
        return redisTemplate.delete(redisKeys.getPlayingList()+houseId);
    }

    @Override
    public Long leftPush(Music pick,String houseId) {
        return redisTemplate.opsForList()
                .leftPush(redisKeys.getPlayingList()+houseId, pick);
    }

    @Override
    public Music pickToPlaying(String houseId) {
        return (Music) redisTemplate.opsForList()
                .rightPopAndLeftPush(redisKeys.getPickList()+houseId, redisKeys.getPlayingList()+houseId);
    }

    // 选择和移动在 Redis 内一起执行，避免空队列取随机数或清空后又推回旧歌曲。
    private static final DefaultRedisScript<Music> RANDOM_TO_PLAYING = new DefaultRedisScript<>(
            "local n = redis.call('LLEN', KEYS[1]); if n == 0 then return nil end; " +
            "local track = redis.call('LINDEX', KEYS[1], math.random(n) - 1); " +
            "redis.call('LREM', KEYS[1], 1, track); redis.call('LPUSH', KEYS[2], track); return track",
            Music.class);

    @Override
    public Music randomToPlaying(String houseId) {
        return (Music) redisTemplate.execute(RANDOM_TO_PLAYING, Arrays.asList(
                redisKeys.getPickList() + houseId, redisKeys.getPlayingList() + houseId));
    }

    @Override
    public void keepTheOne(String houseId) {
        redisTemplate.opsForList()
                .trim(redisKeys.getPlayingList()+houseId, 0, 0);
    }

    @Override
    public Music getPlaying(String houseId) {
        return (Music) redisTemplate.opsForList()
                .index(redisKeys.getPlayingList()+houseId, 0);
    }

}
