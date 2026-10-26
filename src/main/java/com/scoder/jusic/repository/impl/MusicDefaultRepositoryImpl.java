package com.scoder.jusic.repository.impl;

import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.repository.MusicDefaultRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Repository;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * @author H
 */
@Repository
public class MusicDefaultRepositoryImpl implements MusicDefaultRepository {

    /**
     * 重建一轮时，把「上一首刚播过的」排到本轮最后用的分数。
     * 其余成员分数都在 [0, 1)，所以它一定排在最后。
     */
    private static final double LAST_PLAYED_SCORE = 2.0D;

    @Autowired
    private JusicProperties jusicProperties;
    @Autowired
    private JusicProperties.RedisKeys redisKeys;
    @Autowired
    private RedisTemplate redisTemplate;

    private String setKey(String houseId) {
        return redisKeys.getDefaultSet() + "_" + houseId;
    }

    private String cycleKey(String houseId) {
        return redisKeys.getDefaultCycle() + "_" + houseId;
    }

    private String badKey(String houseId) {
        return redisKeys.getDefaultBad() + "_" + houseId;
    }

    private String sourcesKey(String houseId) {
        return redisKeys.getDefaultSources() + "_" + houseId;
    }

    private String sourceSetKey(String houseId, String source) {
        return redisKeys.getDefaultSourceSet() + "_" + houseId + "_" + source;
    }

    private String manualKey(String houseId) {
        return redisKeys.getDefaultManual() + "_" + houseId;
    }

    private String metaKey(String houseId) {
        return redisKeys.getDefaultMeta() + "_" + houseId;
    }

    @Override
    public Boolean destroy(String houseId) {
        redisTemplate.delete(setKey(houseId));
        redisTemplate.delete(cycleKey(houseId));
        redisTemplate.delete(badKey(houseId));
        return true;
    }

    @Override
    public Long initialize(String houseId) {
        return redisTemplate.opsForSet()
                .add(setKey(houseId), JusicProperties.getDefaultListForRepository().toArray());
    }

    /**
     * set
     *
     * @return long
     */
    @Override
    public Long size(String houseId) {
        return redisTemplate.opsForSet()
                .size(setKey(houseId));
    }

    @Override
    public Set<String> members(String houseId) {
        Set members = redisTemplate.opsForSet().members(setKey(houseId));
        return members == null ? new HashSet<>() : (Set<String>) members;
    }

    @Override
    public boolean contains(String id, String houseId) {
        return Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(setKey(houseId), id));
    }

    @Override
    public String cyclePop(String houseId) {
        Set<String> first = redisTemplate.opsForZSet().range(cycleKey(houseId), 0, 0);
        if (first == null || first.isEmpty()) {
            return null;
        }
        String id = first.iterator().next();
        redisTemplate.opsForZSet().remove(cycleKey(houseId), id);
        return id;
    }

    @Override
    public void cycleRefill(String houseId, String lastPlayedId) {
        Set<String> members = this.members(houseId);
        redisTemplate.delete(cycleKey(houseId));
        if (members.isEmpty()) {
            return;
        }
        Set<ZSetOperations.TypedTuple<String>> tuples = new HashSet<>(members.size());
        for (String id : members) {
            tuples.add(new DefaultTypedTuple<>(id, ThreadLocalRandom.current().nextDouble()));
        }
        redisTemplate.opsForZSet().add(cycleKey(houseId), tuples);
        // 跨轮防连续：上一首如果还在歌单里，排到本轮最后，避免「刚播完又第一个播」
        if (lastPlayedId != null && members.contains(lastPlayedId)) {
            redisTemplate.opsForZSet().add(cycleKey(houseId), lastPlayedId, LAST_PLAYED_SCORE);
        }
    }

    @Override
    public Long cycleSize(String houseId) {
        return redisTemplate.opsForZSet().size(cycleKey(houseId));
    }

    @Override
    public void markBad(String id, String houseId) {
        long now = System.currentTimeMillis();
        Long quarantine = jusicProperties.getQuarantineTime();
        long retryAt = now + (quarantine == null ? 21600000L : quarantine);
        // 顺手清掉已经过期的隔离记录，避免 ZSET 无限增长
        redisTemplate.opsForZSet().removeRangeByScore(badKey(houseId), 0, now);
        redisTemplate.opsForZSet().add(badKey(houseId), id, retryAt);
    }

    @Override
    public boolean isBad(String id, String houseId) {
        Double retryAt = redisTemplate.opsForZSet().score(badKey(houseId), id);
        return retryAt != null && retryAt > System.currentTimeMillis();
    }

    @Override
    public Set<String> sources(String houseId) {
        Set sources = redisTemplate.opsForSet().members(sourcesKey(houseId));
        return sources == null ? new HashSet<>() : (Set<String>) sources;
    }

    @Override
    public void addSource(String houseId, String source) {
        redisTemplate.opsForSet().add(sourcesKey(houseId), source);
    }

    @Override
    public void removeSource(String houseId, String source) {
        redisTemplate.opsForSet().remove(sourcesKey(houseId), source);
        redisTemplate.delete(sourceSetKey(houseId, source));
        redisTemplate.opsForHash().delete(metaKey(houseId), syncedFlag(source));
    }

    @Override
    public Set<String> sourceMembers(String houseId, String source) {
        Set members = redisTemplate.opsForSet().members(sourceSetKey(houseId, source));
        return members == null ? new HashSet<>() : (Set<String>) members;
    }

    @Override
    public boolean hasSourceMembers(String houseId, String source) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(sourceSetKey(houseId, source)))
                || Boolean.TRUE.equals(redisTemplate.opsForHash().hasKey(metaKey(houseId), syncedFlag(source)));
    }

    @Override
    public void replaceSourceMembers(String houseId, String source, String[] ids) {
        String key = sourceSetKey(houseId, source);
        redisTemplate.delete(key);
        if (ids != null && ids.length > 0) {
            redisTemplate.opsForSet().add(key, (Object[]) ids);
        }
        // 空歌单也要留下「已经同步过且为空」的痕迹，
        // 否则下次拉取失败时无法区分「歌单被删空了」和「从来没拉到过」
        redisTemplate.opsForHash().put(metaKey(houseId), syncedFlag(source), "1");
    }

    private String syncedFlag(String source) {
        return "synced:" + source;
    }

    @Override
    public Set<String> manualMembers(String houseId) {
        Set members = redisTemplate.opsForSet().members(manualKey(houseId));
        return members == null ? new HashSet<>() : (Set<String>) members;
    }

    @Override
    public void addManual(String[] ids, String houseId) {
        if (ids != null && ids.length > 0) {
            redisTemplate.opsForSet().add(manualKey(houseId), (Object[]) ids);
        }
    }

    @Override
    public void destroyAll(String houseId) {
        for (String source : this.sources(houseId)) {
            redisTemplate.delete(sourceSetKey(houseId, source));
        }
        redisTemplate.delete(sourcesKey(houseId));
        redisTemplate.delete(manualKey(houseId));
        redisTemplate.delete(metaKey(houseId));
        this.destroy(houseId);
    }

    @Override
    public void setLastSync(String houseId, long time, String error) {
        redisTemplate.opsForHash().put(metaKey(houseId), "last_sync", String.valueOf(time));
        redisTemplate.opsForHash().put(metaKey(houseId), "last_error", error == null ? "" : error);
    }

    @Override
    public Long getLastSync(String houseId) {
        Object value = redisTemplate.opsForHash().get(metaKey(houseId), "last_sync");
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public String getLastError(String houseId) {
        Object value = redisTemplate.opsForHash().get(metaKey(houseId), "last_error");
        return value == null ? "" : value.toString();
    }

    @Override
    public void remove(String id, String houseId) {
        redisTemplate.opsForSet().remove(setKey(houseId), id);
        redisTemplate.opsForZSet().remove(cycleKey(houseId), id);
    }

    @Override
    public Long add(String[] value, String houseId) {
        Long added = redisTemplate.opsForSet().add(setKey(houseId), value);
        // 本轮正在播时，新歌随机插进本轮剩余顺序里，不用等下一轮
        Long cycleSize = this.cycleSize(houseId);
        if (cycleSize != null && cycleSize > 0) {
            for (String id : value) {
                if (id == null) {
                    continue;
                }
                if (redisTemplate.opsForZSet().score(cycleKey(houseId), id) == null) {
                    redisTemplate.opsForZSet().add(cycleKey(houseId), id, ThreadLocalRandom.current().nextDouble());
                }
            }
        }
        return added;
    }
}
