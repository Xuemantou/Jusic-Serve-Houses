package com.scoder.jusic.controller;

import com.scoder.jusic.common.message.Response;
import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.common.page.Page;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.*;
import com.scoder.jusic.model.MessageType;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.SessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Controller;
import lombok.extern.slf4j.Slf4j;
import java.util.List;

/** 音乐、歌单和用户搜索消息入口。 */
@Controller
@Slf4j
public class MusicSearchController {
    @Autowired private JusicProperties jusicProperties;
    @Autowired private MusicService musicService;
    @Autowired private SessionService sessionService;

    @MessageMapping("/music/search")
    public void search(Music music, HulkPage hulkPage, StompHeaderAccessor accessor) {
        String sessionId = accessor.getHeader("simpSessionId").toString();
        String houseId = (String)accessor.getSessionAttributes().get("houseId");
        if ((music.getName() == null || music.getName() == "") && !"ai".equals(music.getSource())) {//ai 的歌单不判断搜索词空
            log.info("session: {} 尝试搜索音乐, 但关键字为空", sessionId);
            sessionService.send(sessionId, MessageType.NOTICE, Response.failure((Object) null, "请输入要搜索的关键字"),houseId);
            return;
        }
        Page<List<Music>> page = musicService.search(music, hulkPage);
        log.info("session: {} 尝试搜索音乐, 关键字: {}, 即将向该用户推送结果", accessor.getHeader("simpSessionId"), music.getName());
        sessionService.send(sessionId, MessageType.SEARCH, Response.success(page, "搜索结果"),houseId);
    }

    @MessageMapping("/music/searchsonglist")
    public void searchsonglist(SongList songList, HulkPage hulkPage, StompHeaderAccessor accessor) {
        String sessionId = accessor.getHeader("simpSessionId").toString();
        String houseId = (String)accessor.getSessionAttributes().get("houseId");
        if (("qq_user".equals(songList.getSource()) || "wy_user".equals(songList.getSource())) && (songList.getName() == null || songList.getName() == "")) {
            sessionService.send(sessionId, MessageType.NOTICE, Response.failure((Object) null, "请输入要搜索的用户帐号"),houseId);
            return;
        }
        Page<List<SongList>> page = musicService.search(songList, hulkPage);
        log.info("链接：{}",jusicProperties.getMusicServeDomain());
        log.info("session: {} 尝试搜索歌单, 关键字: {},{}, 即将向该用户推送结果", accessor.getHeader("simpSessionId"), songList.getName(),songList.getSource());
        sessionService.send(sessionId, MessageType.SEARCH_SONGLIST, Response.success(page, "搜索结果"),houseId);
    }

    @MessageMapping("/music/searchuser")
    public void searchuser(MusicUser musicUser, HulkPage hulkPage, StompHeaderAccessor accessor) {
        String sessionId = accessor.getHeader("simpSessionId").toString();
        String houseId = (String)accessor.getSessionAttributes().get("houseId");
        if (musicUser.getNickname() == null || "".equals(musicUser.getNickname())) {
            sessionService.send(sessionId, MessageType.NOTICE, Response.failure((Object) null, "请输入要搜索的用户昵称"),houseId);
            return;
        }
        Page<List<MusicUser>> page = musicService.search(musicUser, hulkPage);
        log.info("session: {} 尝试搜索用户, 关键字: {},{}, 即将向该用户推送结果", accessor.getHeader("simpSessionId"), musicUser.getNickname(),musicUser.getSource());
        sessionService.send(sessionId, MessageType.SEARCH_USER, Response.success(page, "搜索结果"),houseId);
    }
}
