package com.scoder.jusic.service.music;

import com.alibaba.fastjson.JSONArray;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.repository.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlaybackTest {
    private final MusicPickRepository picks = mock(MusicPickRepository.class);
    private final MusicPlayingRepository playing = mock(MusicPlayingRepository.class);
    private final ConfigRepository config = mock(ConfigRepository.class);
    private final MusicQueueService queue = new MusicQueueService(picks, playing, mock(SessionRepository.class),
            mock(MusicBlackRepository.class));
    private final PlaylistRotationService rotation = mock(PlaylistRotationService.class);
    private final TrackService tracks = mock(TrackService.class);
    private final PlaybackService playback = new PlaybackService(playing, config, queue, rotation, tracks);

    private Music track(String id) {
        Music m = new Music();
        m.setId(id);
        m.setName(id);
        return m;
    }

    @Test
    void snapshotsAreIndependentAndTolerateMissingPlaybackAndLegacyNulls() {
        Music older = track("older");
        older.setLyric("private");
        older.setPickTime(1);
        older.setIps(null);
        Music newer = track("newer");
        newer.setPickTime(4000000000L);
        List<Music> original = Collections.unmodifiableList(Arrays.asList(newer, null, older));
        when(picks.getPickMusicList("r")).thenReturn(original);
        assertEquals("older", queue.getPickList("r").getFirst().getId());
        LinkedList<Music> sorted = queue.getSortedPickList(original, "r");
        assertEquals(2, sorted.size());
        assertEquals("older", sorted.getFirst().getId());
        assertEquals("", sorted.getFirst().getLyric());
        assertNull(sorted.getLast().getIps());
        assertEquals("private", older.getLyric());
        assertNotNull(newer.getIps());
    }

    @Test
    void loopingSingleDoesNotConsumeQueueAndListLoopRequeuesPrevious() {
        Music current = track("old");
        current.setTopTime(5L);
        Music next = track("next");
        when(playing.getPlaying("r")).thenReturn(current);
        when(config.getMusicCircleModel("r")).thenReturn(true, false);
        when(config.getListCircleModel("r")).thenReturn(true);
        assertSame(current, playback.musicSwitch("r"));
        verify(playing, never()).pickToPlaying(anyString());
        when(playing.pickToPlaying("r")).thenReturn(next);
        assertSame(next, playback.musicSwitch("r"));
        verify(picks).leftPush(current, "r");
        assertNull(current.getTopTime());
        assertTrue(current.getIps().isEmpty());
        verifyNoInteractions(rotation);
    }

    @Test
    void emptyRandomQueueFallsBackAndPreservesQqRotationKey() {
        Music current = track("qq-id");
        current.setSource("qq");
        when(playing.getPlaying("r")).thenReturn(current);
        when(config.getRandomModel("r")).thenReturn(true);
        assertNull(playback.musicSwitch("r"));
        verify(playing).randomToPlaying("r");
        verify(rotation).nextFromDefaultPlayList("r", "qq-id___qq");
        verifyNoInteractions(tracks);
    }

    @Test
    void skipRequiresEnoughDistinctVoters() {
        SkipVoteService votes = new SkipVoteService(mock(MusicVoteRepository.class), config, new JusicProperties());
        when(config.getVoteRate("r")).thenReturn(0.5f);
        assertFalse(votes.passed("r", 1, 3));
        assertTrue(votes.passed("r", 2, 3));
        assertFalse(votes.passed("r", 1, 0));
        assertFalse(votes.passed("r", 0, 3));
    }

    @Test
    void incompleteResponseIsNotAnEmptyPlaylist() {
        assertNull(PlaylistSourceClient.trackIds(null, "id", ""));
        assertNull(PlaylistSourceClient.trackIds(JSONArray.parseArray("[{\"id\":1},{}]"), "id", ""));
        assertNull(PlaylistSourceClient.trackIds(JSONArray.parseArray("[null]"), "songmid", "___qq"));
        assertArrayEquals(new String[0], PlaylistSourceClient.trackIds(new JSONArray(), "id", ""));
        assertArrayEquals(new String[]{"mid___qq"},
                PlaylistSourceClient.trackIds(JSONArray.parseArray("[{\"songmid\":\"mid\"}]"), "songmid", "___qq"));
    }

    @Test
    void removingUnknownSourceCannotEraseLegacySongs() {
        MusicDefaultRepository repo = mock(MusicDefaultRepository.class);
        DefaultPlaylistService service = new DefaultPlaylistService(repo, null, null);
        when(repo.members("r")).thenReturn(Collections.singleton("legacy"));
        assertEquals(0, service.removeDefaultPlaylistSource("r", "wy:123"));
        verify(repo, never()).removeSource(anyString(), anyString());
        verify(repo, never()).remove(anyString(), anyString());
    }

    @Test
    void missingSnapshotPreventsDeletionEvenWhenAnotherSourceIsRemoved() {
        MusicDefaultRepository repo = mock(MusicDefaultRepository.class);
        DefaultPlaylistService service = new DefaultPlaylistService(repo, null, null);
        when(repo.sources("r")).thenReturn(new HashSet<>(Arrays.asList("qq:1", "wy:2")),
                Collections.singleton("wy:2"));
        when(repo.members("r")).thenReturn(Collections.singleton("saved"));
        when(repo.hasSourceMembers("r", "wy:2")).thenReturn(false);
        assertEquals(0, service.removeDefaultPlaylistSource("r", "qq:1"));
        verify(repo).removeSource("r", "qq:1");
        verify(repo, never()).remove(anyString(), anyString());
    }
}
