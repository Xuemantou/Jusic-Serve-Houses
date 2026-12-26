package com.scoder.jusic.job;

import com.scoder.jusic.common.message.Response;
import com.scoder.jusic.configuration.HouseContainer;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.House;
import com.scoder.jusic.model.MessageType;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.repository.ConfigRepository;
import com.scoder.jusic.repository.MusicPlayingRepository;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.SessionService;
import com.scoder.jusic.service.music.SkipVoteService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.PreDestroy;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;

/** 同一房间同时只允许一个切歌任务，慢音源不阻塞其他房间的正常播放。 */
@Component
@Slf4j
public class MusicJob {
    private static final long RETRY_DELAY_MS = 5000;
    private final ExecutorService executor;
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> retryAt = new ConcurrentHashMap<>();
    private final JusicProperties properties;
    private final MusicPlayingRepository playing;
    private final ConfigRepository config;
    private final SkipVoteService votes;
    private final SessionService sessions;
    private final MusicService musicService;
    private final HouseContainer houses;

    public MusicJob(JusicProperties properties, MusicPlayingRepository playing, ConfigRepository config,
                    SkipVoteService votes, SessionService sessions, MusicService musicService, HouseContainer houses) {
        int cores = Runtime.getRuntime().availableProcessors();
        this.executor = new ThreadPoolExecutor(cores + 1, cores * 2, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(Math.max(1, properties.getHouseSize() / 3)),
                new ThreadPoolExecutor.CallerRunsPolicy());
        this.properties = properties;
        this.playing = playing;
        this.config = config;
        this.votes = votes;
        this.sessions = sessions;
        this.musicService = musicService;
        this.houses = houses;
    }

    @Scheduled(fixedRate = 500)
    void sendIfSufficient() {
        long now = System.currentTimeMillis();
        retryAt.entrySet().removeIf(entry -> entry.getValue() <= now);
        for (House house : houses.getHouses()) {
            String id = house.getId();
            if (running.contains(id) || retryAt.containsKey(id)) continue;
            try {
                int online = properties.getSessions(id).size();
                if (online == 0) {
                    if (!JusicProperties.HOUSE_DEFAULT_ID.equals(id) && !Boolean.TRUE.equals(house.getEnableStatus())
                            && house.getCreateTime() != null && now - house.getCreateTime() > 20000) {
                        houses.destroy(id);
                    }
                } else if (shouldSwitch(id, online, now) && running.add(id)) {
                    executor.execute(() -> {
                        try {
                            processHouse(house);
                        } catch (RuntimeException e) {
                            retryLater(id, e);
                        } finally {
                            running.remove(id);
                        }
                    });
                }
            } catch (RuntimeException e) {
                retryLater(id, e);
            }
        }
    }

    private boolean shouldSwitch(String id, int online, long now) {
        if (Boolean.TRUE.equals(config.getPushSwitch(id)) || playing.getPlaying(id) == null) return true;
        Long duration = config.getLastMusicDuration(id);
        Long start = config.getLastMusicPushTime(id);
        return duration == null || start == null || now - start >= duration
                || votes.passed(id, votes.getVoteCount(id), online);
    }

    private void processHouse(House house) {
        String id = house.getId();
        if (houses.get(id) != house || properties.getSessions(id).isEmpty()) return;
        Music track = musicService.musicSwitch(id);
        // 取链耗时较长。房间可能已被删除，不能重新写入其配置。
        if (houses.get(id) != house) return;
        if (track == null) {
            retryAt.put(id, System.currentTimeMillis() + RETRY_DELAY_MS);
            return;
        }
        long now = System.currentTimeMillis();
        if (track.getDuration() == null || track.getDuration() <= 0) track.setDuration(300000L);
        track.setPushTime(now);
        playing.leftPush(track, id);
        playing.keepTheOne(id);
        config.setLastMusicPushTimeAndDuration(now, track.getDuration(), id);
        config.setPushSwitch(false, id);
        votes.reset(id);
        sessions.send(MessageType.MUSIC, Response.success(track, "正在播放"), id);
        sessions.send(MessageType.PICK, Response.success(musicService.getPickList(id), "播放列表"), id);
    }

    private void retryLater(String id, RuntimeException error) {
        // Redis 或音源瞬时故障不能删除房间配置、管理权限及当前播放状态。
        retryAt.put(id, System.currentTimeMillis() + RETRY_DELAY_MS);
        log.warn("房间 {} 播放任务失败，稍后重试", id, error);
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }
}
