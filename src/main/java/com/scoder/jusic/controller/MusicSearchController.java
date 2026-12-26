package com.scoder.jusic.controller;

import com.scoder.jusic.common.message.Response;
import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.model.MessageType;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.model.MusicUser;
import com.scoder.jusic.model.SongList;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.SessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Controller;

import static org.springframework.util.StringUtils.hasText;

/** 音乐、歌单和用户搜索消息入口。 */
@Controller
@RequiredArgsConstructor
public class MusicSearchController {
    private final MusicService musicService;
    private final SessionService sessionService;

    @MessageMapping("/music/search")
    public void search(Music music, HulkPage hulkPage, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessionService, accessor);
        // AI 歌单允许空关键字。
        if (!hasText(music.getName()) && !"ai".equals(music.getSource())) {
            request.reject("请输入要搜索的关键字");
            return;
        }
        if (!validPage(hulkPage, request)) return;
        request.reply(MessageType.SEARCH, Response.success(musicService.search(music, hulkPage), "搜索结果"));
    }

    @MessageMapping("/music/searchsonglist")
    public void searchsonglist(SongList songList, HulkPage hulkPage, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessionService, accessor);
        String source = songList.getSource();
        if (("qq_user".equals(source) || "wy_user".equals(source)) && !hasText(songList.getName())) {
            request.reject("请输入要搜索的用户帐号");
            return;
        }
        if (!validPage(hulkPage, request)) return;
        request.reply(MessageType.SEARCH_SONGLIST, Response.success(musicService.search(songList, hulkPage), "搜索结果"));
    }

    @MessageMapping("/music/searchuser")
    public void searchuser(MusicUser musicUser, HulkPage hulkPage, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessionService, accessor);
        if (!hasText(musicUser.getNickname())) {
            request.reject("请输入要搜索的用户昵称");
            return;
        }
        if (!validPage(hulkPage, request)) return;
        request.reply(MessageType.SEARCH_USER, Response.success(musicService.search(musicUser, hulkPage), "搜索结果"));
    }

    private boolean validPage(HulkPage page, MusicRequest request) {
        if (page.getPageIndex() <= 0 || page.getPageSize() <= 0
                || (long) page.getPageIndex() * page.getPageSize() > Integer.MAX_VALUE) {
            request.reject("分页参数无效");
            return false;
        }
        return true;
    }
}
