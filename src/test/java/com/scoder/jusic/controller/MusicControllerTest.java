package com.scoder.jusic.controller;

import com.scoder.jusic.common.message.Response;
import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.model.MessageType;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.model.MusicUser;
import com.scoder.jusic.model.SongList;
import com.scoder.jusic.configuration.HouseContainer;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.House;
import com.scoder.jusic.service.ConfigService;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.music.MusicQueueService;
import com.scoder.jusic.service.music.SkipVoteService;
import com.scoder.jusic.service.music.TrackService;
import com.scoder.jusic.service.SessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;

import java.util.*;

import static com.scoder.jusic.model.MessageType.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MusicControllerTest {
    private final MusicService music = mock(MusicService.class);
    private final SessionService sessions = mock(SessionService.class);
    private final MusicSearchController search = new MusicSearchController(music, sessions);
    private final DefaultPlaylistController playlists = new DefaultPlaylistController(music, sessions);
    private final StompHeaderAccessor headers = StompHeaderAccessor.create(StompCommand.SEND);

    @BeforeEach
    void setUp() {
        headers.setSessionId("listener");
        headers.setSessionAttributes(Collections.singletonMap("houseId", "room"));
    }

    private Response<?> reply(MessageType type) {
        ArgumentCaptor<Response> response = ArgumentCaptor.forClass(Response.class);
        verify(sessions).send(eq("listener"), eq(type), response.capture(), eq("room"));
        return response.getValue();
    }

    @Test
    void searchesPreservePagesAndOnlyReplyToRequester() {
        Music track = new Music();
        track.setSource("ai");
        SongList list = new SongList();
        MusicUser user = new MusicUser();
        user.setNickname("user");
        HulkPage page = new HulkPage();
        when(music.search(track, page)).thenReturn(page);
        when(music.search(list, page)).thenReturn(page);
        when(music.search(user, page)).thenReturn(page);
        search.search(track, page, headers);
        search.searchsonglist(list, page, headers);
        search.searchuser(user, page, headers);
        for (MessageType type : Arrays.asList(SEARCH, SEARCH_SONGLIST, SEARCH_USER)) {
            assertSame(page, reply(type).getData());
        }
        verifyNoMoreInteractions(sessions);
    }

    @Test
    void emptySearchDoesNotReachProvider() {
        Music track = new Music();
        track.setName("  ");
        search.search(track, new HulkPage(), headers);
        assertEquals("40000", reply(NOTICE).getCode());
        verifyNoInteractions(music);
    }

    @Test
    void allDefaultPlaylistActionsRequireRoomAdmin() {
        when(sessions.getRole("listener", "room")).thenReturn("picker");
        playlists.setDefaultPlaylist(new SongList(), headers);
        playlists.clearDefaultPlayerList(headers);
        playlists.playlistSize(headers);
        playlists.defaultPlaylistInfo(headers);
        playlists.syncDefaultPlaylist(headers);
        playlists.removeDefaultPlaylistSource(new SongList(), headers);
        verify(sessions, times(6)).send(eq("listener"), eq(NOTICE),
                argThat(r -> "你没有权限".equals(((Response<?>) r).getMessage())), eq("room"));
        verifyNoInteractions(music);
    }

    @Test
    void importSizeAndClearUseOnlyTheDefaultList() {
        when(sessions.getRole("listener", "room")).thenReturn("root");
        SongList list = new SongList();
        list.setId("123，456 789");
        list.setSource("qq");
        playlists.setDefaultPlaylist(list, headers);
        verify(music).addDefaultPlayList("room", new String[]{"123", "456", "789"}, "qq");
        when(music.playlistSize("room")).thenReturn(123L);
        playlists.playlistSize(headers);
        assertEquals(123L, reply(DEFAULT_PLAYLIST).getData());
        verify(music).playlistSize("room");
        playlists.clearDefaultPlayerList(headers);
        verify(music).clearDefaultPlayList("room");
        verifyNoMoreInteractions(music);
    }

    @Test
    void syncWithoutSourcesIsRejected() {
        when(sessions.getRole("listener", "room")).thenReturn("admin");
        playlists.syncDefaultPlaylist(headers);
        assertEquals("40000", reply(NOTICE).getCode());
        verify(music, never()).syncDefaultPlaylist(anyString());
    }

    @Test
    void syncAndRemovalReturnFreshInfoToAdmin() {
        when(sessions.getRole("listener", "room")).thenReturn("admin");
        Map<String, Object> info = Collections.singletonMap("sources", Collections.singletonList("wy:12"));
        Map<String, Object> after = Collections.singletonMap("size", 9L);
        when(music.defaultPlaylistInfo("room")).thenReturn(info, after);
        when(music.syncDefaultPlaylist("room")).thenReturn(new int[]{2, 1});
        playlists.syncDefaultPlaylist(headers);
        assertEquals("同步完成：新增 2 首，移除 1 首", reply(NOTICE).getMessage());
        assertSame(after, reply(DEFAULT_PLAYLIST_INFO).getData());

        clearInvocations(sessions);
        SongList list = new SongList();
        list.setId("wy:12");
        when(music.removeDefaultPlaylistSource("room", "wy:12")).thenReturn(2);
        playlists.removeDefaultPlaylistSource(list, headers);
        assertEquals("已取消同步该歌单，移除 2 首", reply(NOTICE).getMessage());
        assertSame(after, reply(DEFAULT_PLAYLIST_INFO).getData());
    }

    private final HouseContainer houses = mock(HouseContainer.class);
    private final ConfigService config = mock(ConfigService.class);
    private final MusicQueueService queue = mock(MusicQueueService.class);
    private final SkipVoteService votes = mock(SkipVoteService.class);
    private final TrackService tracks = mock(TrackService.class);
    private final MusicController playback = new MusicController(houses, new JusicProperties(), queue,
            tracks, votes, sessions, config);

    @Test
    void missingRoleCannotPickOrSkipInRestrictedRoom() {
        when(houses.get("room")).thenReturn(House.builder().id("room").build());
        when(config.getEnableSearch("room")).thenReturn(false);
        when(config.getEnableSwitch("room")).thenReturn(false);
        playback.pick(new Music(), headers);
        playback.skip(headers);
        verifyNoInteractions(tracks, votes);
        verify(config, never()).setPushSwitch(anyBoolean(), anyString());
        verify(sessions, times(2)).send(eq("listener"), eq(NOTICE),
                argThat(body -> "40000".equals(((Response<?>) body).getCode())), eq("room"));
    }

    @Test
    void pickerCanFillLastSlotAndUsesResolvedSource() {
        when(houses.get("room")).thenReturn(House.builder().id("room").build());
        when(config.getEnableSearch("room")).thenReturn(false);
        when(sessions.getRole("listener", "room")).thenReturn("default,picker");
        when(queue.noDefaultPlaylistSize("room")).thenReturn(2L);
        Music query = new Music();
        query.setSource("qq");
        Music resolved = new Music();
        resolved.setId("123456");
        resolved.setUrl("test");
        when(tracks.resolvePick(query)).thenReturn(resolved);
        when(queue.enqueue("listener", resolved, "room", 3)).thenReturn(MusicQueueService.PickResult.ADDED);
        playback.pick(query, headers);
        verify(queue).enqueue("listener", resolved, "room", 3);
        assertEquals("wy", resolved.getSource());
        verify(sessions).send(eq(PICK), any(), eq("room"));
        verify(sessions, times(2)).send(eq(NOTICE), any(), eq("room"));
    }

    @Test
    void skipByAdminDoesNotConsumeAVoteAndModesStayExclusive() {
        when(sessions.getRole("listener", "room")).thenReturn("admin");
        playback.skip(headers);
        verify(config).setPushSwitch(true, "room");
        verifyNoInteractions(votes);
        playback.musicListModel(true, headers);
        verify(config).setListCircleModel(true, "room");
        verify(config).setMusicCircleModel(false, "room");
        playback.goodModel(true, headers);
        verify(sessions).send(eq(GOODMODEL), argThat(body ->
                "GOOD".equals(((Response<?>) body).getData())), eq("room"));
    }

    @Test
    void nonAdminCannotReorderOrClearAndOnlyDeletesOwnRequests() {
        when(sessions.getRole("listener", "room")).thenReturn("default");
        assertEquals("40000", playback.modifyPickOrder(new LinkedList<>(), headers).getCode());
        playback.clearPlayerList(headers);
        verifyNoInteractions(queue);
        Music request = new Music();
        request.setId("name");
        request.setSessionId("somebody-else");
        playback.deletePickMusic(request, headers);
        verify(queue).deletePickMusic(request, "room");
        assertEquals("listener", request.getSessionId());
        assertEquals("name", request.getName());
    }

    @Test
    void invalidPagesNeverReachProvider() {
        HulkPage page = new HulkPage();
        page.setPageSize(0);
        search.searchsonglist(new SongList(), page, headers);
        assertEquals("40000", reply(NOTICE).getCode());
        verifyNoInteractions(music);
    }
}
