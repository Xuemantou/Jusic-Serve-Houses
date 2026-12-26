package com.scoder.jusic.service.music;

import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.repository.*;
import com.scoder.jusic.service.MailService;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.SessionService;
import com.scoder.jusic.service.imp.MusicServiceImpl;
import com.scoder.jusic.util.QQTrackUrlReq2;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MusicServicesTest {
    private final MusicDefaultRepository repository = mock(MusicDefaultRepository.class);
    private final TrackService tracks = mock(TrackService.class);
    private final TrackFallbackService fallback = mock(TrackFallbackService.class);
    private final PlaylistRotationService rotation = new PlaylistRotationService(repository, tracks, fallback);

    @Test
    void originalEntryPointResolvesWithAllMusicServices() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.register(MusicServiceImpl.class);
            context.getBeanFactory().registerSingleton("jusicProperties", new JusicProperties());
            context.scan("com.scoder.jusic.service.music");
            for (Class<?> type : new Class<?>[]{MusicPickRepository.class, MusicPlayingRepository.class,
                    MusicVoteRepository.class, SessionRepository.class, MusicBlackRepository.class,
                    ConfigRepository.class, RetainKeyRepository.class, QQTrackUrlReq2.class,
                    MailService.class, SessionService.class}) {
                context.getBeanFactory().registerSingleton(type.getSimpleName(), mock(type));
            }
            context.getBeanFactory().registerSingleton("playlists", repository);
            context.refresh();
            MusicService service = context.getBean(MusicService.class);
            when(repository.size("room")).thenReturn(5L);
            assertEquals(5L, service.playlistSize("room"));
            assertArrayEquals(new int[]{0, 0}, service.syncDefaultPlaylist("room"));
            assertNull(service.musicSwitch("empty"));
        }
    }

    @Test
    void searchRoutesPlaylistsRadioAndKeywordsToTheirProviders() {
        QqSearchProvider qq = mock(QqSearchProvider.class);
        NeteaseSearchProvider wy = mock(NeteaseSearchProvider.class);
        AiSearchProvider ai = mock(AiSearchProvider.class);
        MusicSearchService search = new MusicSearchService(new JusicProperties(), wy, qq, ai);
        Music query = new Music();
        HulkPage page = new HulkPage();
        query.setName("*123");
        query.setSource("qq");
        search.search(query, page);
        verify(qq).playlistTracks("123", page);
        query.setSource("wydt");
        search.search(query, page);
        verify(wy).radioPrograms("123", page);
        query.setSource("wy");
        query.setName("keyword");
        search.search(query, page);
        verify(wy).searchTracks(query, page);
        query.setSource("ai");
        search.search(query, page);
        verify(ai).searchTracks(query, page);
        verifyNoMoreInteractions(qq, wy, ai);
    }

    @Test
    void emptyRoomUsesSharedCycleAndQuarantinesUnplayableTracks() {
        when(repository.size("room")).thenReturn(0L);
        when(repository.size("")).thenReturn(2L);
        when(repository.cyclePop("")).thenReturn(null, "bad", "ok___qq");
        when(repository.contains(anyString(), eq(""))).thenReturn(true);
        Music playable = new Music();
        playable.setUrl("test");
        when(tracks.getQQMusicById("ok", null)).thenReturn(playable);

        assertSame(playable, rotation.nextFromDefaultPlayList("room", "last"));
        verify(repository).cycleRefill("", "last");
        verify(fallback).fallbackSourceMusic("", "bad");
        verify(repository).markBad("bad", "");
        verify(repository, never()).remove(anyString(), anyString());
    }

    @Test
    void failedFetchReusesLastSnapshotAndKeepsManualTracks() {
        PlaylistSourceClient client = mock(PlaylistSourceClient.class);
        DefaultPlaylistService playlists = new DefaultPlaylistService(repository, client, mock(SessionService.class));
        when(repository.sources("room")).thenReturn(Collections.singleton("wy:123"));
        when(repository.hasSourceMembers("room", "wy:123")).thenReturn(true);
        when(repository.sourceMembers("room", "wy:123")).thenReturn(Collections.singleton("saved"));
        when(repository.manualMembers("room")).thenReturn(Collections.singleton("manual"));
        when(repository.members("room")).thenReturn(Collections.singleton("saved"));
        when(client.fetchNetease("123")).thenReturn(null);

        assertArrayEquals(new int[]{1, 0}, playlists.syncDefaultPlaylist("room"));
        verify(client).fetchNetease("123");
        verify(repository).add(new String[]{"manual"}, "room");
        verify(repository, never()).replaceSourceMembers(anyString(), anyString(), any());
        verify(repository, never()).remove(anyString(), anyString());
    }
}
