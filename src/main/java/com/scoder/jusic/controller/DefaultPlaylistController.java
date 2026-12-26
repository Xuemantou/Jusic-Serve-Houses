package com.scoder.jusic.controller;

import com.scoder.jusic.common.message.Response;
import com.scoder.jusic.model.MessageType;
import com.scoder.jusic.model.SongList;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.SessionService;
import com.scoder.jusic.util.StringUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Controller;

import java.util.List;

import static org.springframework.util.StringUtils.hasText;

/** 默认歌单与同步源管理。管理面板数据只回给发起请求的管理员。 */
@Controller
@RequiredArgsConstructor
public class DefaultPlaylistController {
    private final MusicService musicService;
    private final SessionService sessionService;

    @MessageMapping("/music/setDefaultPlaylist")
    public void setDefaultPlaylist(SongList songList, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessionService, accessor);
        if (!request.requireAdmin()) return;
        if (songList == null || !hasText(songList.getId())) {
            request.reject("歌单id不能为空");
            return;
        }
        if (!StringUtils.isPlayListIds(songList.getId())) {
            request.reject("多个歌单id以逗号或者空格隔开");
            return;
        }
        Integer count = musicService.addDefaultPlayList(request.houseId,
                StringUtils.splitPlayListIds(songList.getId()), songList.getSource());
        if (count == null) {
            request.reject("不支持的歌单来源");
            return;
        }
        request.confirm("已添加" + count + "首歌至默认播放列表");
    }

    @MessageMapping("/music/clearDefaultPlayList")
    public void clearDefaultPlayerList(StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessionService, accessor);
        if (!request.requireAdmin()) return;
        musicService.clearDefaultPlayList(request.houseId);
        request.confirm("清空列表成功");
    }

    @MessageMapping("/music/playlistSize")
    public void playlistSize(StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessionService, accessor);
        if (!request.requireAdmin()) return;
        request.reply(MessageType.DEFAULT_PLAYLIST,
                Response.success(musicService.playlistSize(request.houseId), "默认列表歌曲数"));
    }

    @MessageMapping("/music/defaultPlaylistInfo")
    public void defaultPlaylistInfo(StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessionService, accessor);
        if (request.requireAdmin()) sendDefaultPlaylistInfo(request);
    }

    @MessageMapping("/music/syncDefaultPlaylist")
    public void syncDefaultPlaylist(StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessionService, accessor);
        if (!request.requireAdmin()) return;
        Object sources = musicService.defaultPlaylistInfo(request.houseId).get("sources");
        if (!(sources instanceof List) || ((List<?>) sources).isEmpty()) {
            request.reject("还没有配置同步源，请先添加歌单");
            return;
        }
        int[] diff = musicService.syncDefaultPlaylist(request.houseId);
        request.confirm("同步完成：新增 " + diff[0] + " 首，移除 " + diff[1] + " 首");
        sendDefaultPlaylistInfo(request);
    }

    @MessageMapping("/music/removeDefaultPlaylistSource")
    public void removeDefaultPlaylistSource(SongList songList, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessionService, accessor);
        if (!request.requireAdmin()) return;
        if (songList == null || !hasText(songList.getId())) {
            request.reject("同步源不能为空");
            return;
        }
        Integer removed = musicService.removeDefaultPlaylistSource(request.houseId, songList.getId());
        request.confirm("已取消同步该歌单" + (removed != null && removed > 0 ? "，移除 " + removed + " 首" : ""));
        sendDefaultPlaylistInfo(request);
    }

    private void sendDefaultPlaylistInfo(MusicRequest request) {
        request.reply(MessageType.DEFAULT_PLAYLIST_INFO,
                Response.success(musicService.defaultPlaylistInfo(request.houseId), "默认歌单同步信息"));
    }
}
