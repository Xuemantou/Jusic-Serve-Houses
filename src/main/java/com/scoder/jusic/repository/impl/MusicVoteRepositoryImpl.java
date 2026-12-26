package com.scoder.jusic.repository.impl;

import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.repository.MusicVoteRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Repository;

import java.util.Set;

/**
 * @author H
 */
@Repository
@Slf4j
public class MusicVoteRepositoryImpl implements MusicVoteRepository {

    @Autowired
    private JusicProperties.RedisKeys redisKeys;
    @Autowired
    private RedisTemplate redisTemplate;

    @Override
    public Boolean destroy(String houseId) {
        return redisTemplate.delete(redisKeys.getSkipSet()+houseId);
    }

    @Override
    public Long add(String houseId,Object... value) {
        return redisTemplate.opsForSet()
                .add(redisKeys.getSkipSet()+houseId, value);
    }

    @Override
    public Long size(String houseId) {
        return redisTemplate.opsForSet()
                .size(redisKeys.getSkipSet()+houseId);
    }

    @Override
    public void reset(String houseId) {
        destroy(houseId);
    }

    @Override
    public Set members(String houseId) {
        return redisTemplate.opsForSet()
                .members(redisKeys.getSkipSet()+houseId);
    }

    @Override
    public Long remove(String sessionId,String houseId) {
        return redisTemplate.opsForSet()
                .remove(redisKeys.getSkipSet()+houseId, sessionId);
    }
}
