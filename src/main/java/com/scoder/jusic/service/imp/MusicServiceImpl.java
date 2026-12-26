package com.scoder.jusic.service.imp;

import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.common.page.Page;
import com.scoder.jusic.model.*;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.music.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 兼容原有接口的应用服务入口，具体职责由领域服务承担。 */
@Service
@RequiredArgsConstructor
public class MusicServiceImpl implements MusicService {
    private final PlaybackService playback;
    private final MusicQueueService queue;
    private final SkipVoteService votes;
    private final TrackService tracks;
    private final NeteaseAccountService account;
    private final MusicSearchService searchService;
    private final DefaultPlaylistService playlists;

    public Music toPick(String sessionId, Music music, String houseId, String source) { return queue.toPick(sessionId, music, houseId, source); }
    public Music toPick(Music music, String houseId) { return queue.toPick(music, houseId); }
    public Music musicSwitch(String houseId) { return playback.musicSwitch(houseId); }
    public LinkedList<Music> getPickList(String houseId) { return queue.getPickList(houseId); }
    public Music getPlaying(String houseId) { return playback.getPlaying(houseId); }
    public LinkedList<Music> getSortedPickList(List<Music> list, String houseId) { return queue.getSortedPickList(list, houseId); }
    public List<Music> getPickListNoPlaying(String houseId) { return queue.getPickListNoPlaying(houseId); }
    public Long modifyPickOrder(LinkedList<Music> list, String houseId) { return queue.modifyPickOrder(list, houseId); }
    public Long vote(String sessionId, String houseId) { return votes.vote(sessionId, houseId); }
    public Long getVoteCount(String houseId) { return votes.getVoteCount(houseId); }
    public boolean deletePickMusic(Music music, String houseId) { return queue.deletePickMusic(music, houseId); }
    public void topPickMusic(Music music, String houseId) { queue.topPickMusic(music, houseId); }
    public Long black(String id, String houseId) { return queue.black(id, houseId); }
    public Long unblack(String id, String houseId) { return queue.unblack(id, houseId); }
    public boolean isBlack(String id, String houseId) { return queue.isBlack(id, houseId); }
    public boolean isPicked(String id, String houseId) { return queue.isPicked(id, houseId); }
    public Object[] getMusicById(String id, String houseId) { return queue.getMusicById(id, houseId); }
    public boolean clearPlayList(String houseId) { return queue.clearPlayList(houseId); }
    public String showBlackMusic(String houseId) { return queue.showBlackMusic(houseId); }
    public Long noDefaultPlaylistSize(String houseId) { return queue.noDefaultPlaylistSize(houseId); }

    public void updateMusicUrl(Music result) { tracks.updateMusicUrl(result); }
    public Music getMusic(String keyword) { return tracks.getMusic(keyword); }
    public Music getQQMusic(Music music) { return tracks.getQQMusic(music); }
    public Music getWYMusic(Music music) { return tracks.getWYMusic(music); }
    public Music getAIMusic(String id) { return tracks.getAIMusic(id); }
    public Music getQQMusicById(String id, String quality) { return tracks.getQQMusicById(id, quality); }
    public Music getWYMusicById(String id, String quality) { return tracks.getWYMusicById(id, quality); }
    public Music getWYDTMusicById(String id, String quality) { return tracks.getWYDTMusicById(id, quality); }
    public String getMusicUrl(String id, String quality) { return tracks.getMusicUrl(id, quality); }
    public String getQQMusicUrl(String id) { return tracks.getQQMusicUrl(id); }

    public void netEaseAutoLogin() { account.netEaseAutoLogin(); }
    public void neteaseRefreshCookie() { account.neteaseRefreshCookie(); }
    public String netEaseLoginByPhone(String phone, String pwd, String md5Pwd, String countryCode) { return account.netEaseLoginByPhone(phone, pwd, md5Pwd, countryCode); }
    public String netEaseLoginByEmail(String email, String pwd, String md5Pwd) { return account.netEaseLoginByEmail(email, pwd, md5Pwd); }
    public void netEaseLoginRefresh() { account.netEaseLoginRefresh(); }
    public void setNetEaseCookie(String cookie) { account.setNetEaseCookie(cookie); }

    public HulkPage search(Music query, HulkPage page) { return searchService.search(query, page); }
    public Page<List<SongList>> search(SongList query, HulkPage page) { return searchService.search(query, page); }
    public Page<List<MusicUser>> search(MusicUser query, HulkPage page) { return searchService.search(query, page); }

    public boolean clearDefaultPlayList(String houseId) { return playlists.clearDefaultPlayList(houseId); }
    public Integer addDefaultPlayList(String houseId, String[] ids, String source) { return playlists.addDefaultPlayList(houseId, ids, source); }
    public int[] syncDefaultPlaylist(String houseId) { return playlists.syncDefaultPlaylist(houseId); }
    public Long playlistSize(String houseId) { return playlists.playlistSize(houseId); }
    public Map<String, Object> defaultPlaylistInfo(String houseId) { return playlists.defaultPlaylistInfo(houseId); }
    public Integer removeDefaultPlaylistSource(String houseId, String source) { return playlists.removeDefaultPlaylistSource(houseId, source); }
}
