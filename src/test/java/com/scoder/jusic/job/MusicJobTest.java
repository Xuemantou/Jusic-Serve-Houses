package com.scoder.jusic.job;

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
import org.junit.jupiter.api.*;
import org.mockito.InOrder;
import org.springframework.web.socket.WebSocketSession;

import java.util.Collections;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MusicJobTest {
    private final JusicProperties properties = new JusicProperties();
    private final MusicPlayingRepository playing = mock(MusicPlayingRepository.class);
    private final ConfigRepository config = mock(ConfigRepository.class);
    private final SkipVoteService votes = mock(SkipVoteService.class);
    private final SessionService sessions = mock(SessionService.class);
    private final MusicService music = mock(MusicService.class);
    private final HouseContainer houses = mock(HouseContainer.class);
    private final House room = House.builder().id("room").build();
    private MusicJob job;

    @BeforeEach
    void init() {
        properties.setHouseSize(1);
        properties.getSessions("room").put("listener", mock(WebSocketSession.class));
        when(houses.getHouses()).thenReturn(new CopyOnWriteArrayList<>(Collections.singleton(room)));
        when(houses.get("room")).thenReturn(room);
        job = new MusicJob(properties, playing, config, votes, sessions, music, houses);
    }

    @AfterEach
    void shutdown() {
        job.shutdown();
    }

    @Test
    void slowSelectionDoesNotStartTwoSwitchesAndCommitsBeforeBroadcast() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch ready = new CountDownLatch(1);
        Music next = new Music();
        next.setDuration(0L);
        when(music.musicSwitch("room")).thenAnswer(call -> {
            started.countDown();
            ready.await(3, TimeUnit.SECONDS);
            return next;
        });
        job.sendIfSufficient();
        assertTrue(started.await(3, TimeUnit.SECONDS));
        job.sendIfSufficient();
        ready.countDown();
        verify(sessions, timeout(3000)).send(eq(MessageType.PICK), any(), eq("room"));
        verify(music).musicSwitch("room");
        assertNotNull(next.getPushTime());
        InOrder order = inOrder(playing, config, votes, sessions);
        order.verify(playing).leftPush(next, "room");
        order.verify(playing).keepTheOne("room");
        order.verify(config).setLastMusicPushTimeAndDuration(next.getPushTime(), 300000L, "room");
        order.verify(votes).reset("room");
        order.verify(sessions).send(eq(MessageType.MUSIC), any(), eq("room"));
        order.verify(sessions).send(eq(MessageType.PICK), any(), eq("room"));
    }

    @Test
    void transientFailureBacksOffWithoutDestroyingState() {
        when(config.getPushSwitch("room")).thenThrow(new IllegalStateException("temporary"));
        job.sendIfSufficient();
        job.sendIfSufficient();
        verify(config).getPushSwitch("room");
        verify(config, never()).destroy(anyString());
        verifyNoInteractions(playing, music, sessions);
    }

    @Test
    void idleRoomDoesNotTouchPlayback() {
        properties.removeSessions("room");
        job.sendIfSufficient();
        verifyNoInteractions(playing, config, music, sessions, votes);
    }

    @Test
    void newTrackIsNotSelectedBeforeDueOrQuorum() {
        when(playing.getPlaying("room")).thenReturn(new Music());
        when(config.getLastMusicPushTime("room")).thenReturn(System.currentTimeMillis());
        when(config.getLastMusicDuration("room")).thenReturn(60000L);
        when(votes.getVoteCount("room")).thenReturn(1L);
        when(votes.passed("room", 1, 1)).thenReturn(false, true);
        job.sendIfSufficient();
        verifyNoInteractions(music);
        job.sendIfSufficient();
        verify(music, timeout(3000)).musicSwitch("room");
        verifyNoInteractions(sessions);
    }
}
