package com.scoder.jusic;

import com.scoder.jusic.model.Music;
import com.scoder.jusic.repository.MusicPlayingRepository;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.music.MusicQueueService;
import com.scoder.jusic.service.music.SkipVoteService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** 使用独立的本地 Redis 启动完整应用，包含房间初始化和退出清理。 */
@EnabledIfSystemProperty(named = "jusic.test.redis-port", matches = "[0-9]+")
@SpringBootTest(properties = {
        "spring.redis.host=127.0.0.1", "spring.redis.port=${jusic.test.redis-port}", "spring.redis.password=",
        "jusic.retry-count=0", "jusic.wy-cookie=", "music-api=http://127.0.0.1"
})
class MusicRedisIntegrationTest {
    @Autowired private MusicService music;
    @Autowired private MusicQueueService queue;
    @Autowired private SkipVoteService votes;
    @Autowired private MusicPlayingRepository playing;

    private Music track(String id) {
        Music m = new Music();
        m.setId(id);
        m.setName("track-" + id);
        m.setLyric("lyrics");
        return m;
    }

    @Test
    void redisQueuePreservesOrderAcrossLikesAndRandomMoves() {
        String id = "test-" + UUID.randomUUID();
        try {
            assertNull(playing.randomToPlaying(id));
            LinkedList<Music> order = new LinkedList<>(Arrays.asList(track("1"), track("2"), track("3")));
            assertEquals(3L, music.modifyPickOrder(order, id));
            assertEquals("1", music.getPickList(id).getFirst().getId());
            assertTrue(queue.like("3", "a", id).isAdded());
            assertFalse(queue.like("3", "a", id).isAdded());
            assertEquals(2, queue.like("3", "b", id).getCount());
            assertEquals("3", music.getPickList(id).getFirst().getId());
            assertNull(music.getPickList(id).getFirst().getIps());
            assertTrue(queue.topPickMusic(track("2"), id));
            assertEquals("2", playing.pickToPlaying(id).getId());
            assertEquals("lyrics", music.getPlaying(id).getLyric());
            Set<String> remaining = new HashSet<>();
            remaining.add(playing.randomToPlaying(id).getId());
            remaining.add(playing.randomToPlaying(id).getId());
            assertEquals(new HashSet<>(Arrays.asList("1", "3")), remaining);
            assertNull(playing.randomToPlaying(id));
            assertEquals(0L, music.modifyPickOrder(new LinkedList<>(), id));
            assertEquals(1L, music.vote("listener", id));
            assertEquals(0L, music.vote("listener", id));
            assertEquals(1L, music.getVoteCount(id));
            votes.reset(id);
            assertEquals(0L, music.getVoteCount(id));
        } finally {
            music.clearPlayList(id);
            playing.destroy(id);
            votes.reset(id);
        }
    }

    @Test
    void concurrentRequestsCannotOverfillQueueOrDuplicateATrack() throws Exception {
        String id = "test-" + UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<MusicQueueService.PickResult>> tasks = new ArrayList<>();
            for (int i = 0; i < 24; i++) {
                String trackId = String.valueOf(i % 6);
                tasks.add(() -> queue.enqueue("listener", track(trackId), id, 3));
            }
            int added = 0;
            for (Future<MusicQueueService.PickResult> result : pool.invokeAll(tasks)) {
                if (result.get() == MusicQueueService.PickResult.ADDED) added++;
            }
            assertEquals(3, added);
            List<Music> waiting = music.getPickList(id);
            assertEquals(3, waiting.size());
            assertEquals(3, waiting.stream().map(Music::getId).collect(Collectors.toSet()).size());
        } finally {
            pool.shutdownNow();
            music.clearPlayList(id);
        }
    }
}
