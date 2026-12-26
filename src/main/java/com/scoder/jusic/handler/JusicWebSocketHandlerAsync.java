package com.scoder.jusic.handler;

import com.scoder.jusic.common.message.Response;
import com.scoder.jusic.configuration.HouseContainer;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.House;
import com.scoder.jusic.model.MessageType;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.model.Online;
import com.scoder.jusic.repository.MusicPlayingRepository;
import com.scoder.jusic.repository.MusicVoteRepository;
import com.scoder.jusic.service.ConfigService;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.SessionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import java.util.LinkedList;

/**
 * @author H
 */
@Component
@Slf4j
public class JusicWebSocketHandlerAsync {

    @Autowired
    private JusicProperties musicBar;
    @Autowired
    private MusicPlayingRepository musicPlayingRepository;
    @Autowired
    private SessionService sessionService;
    @Autowired
    private MusicService musicService;
    @Autowired
    private ConfigService configService;
    @Autowired
    private HouseContainer houseContainer;
    @Autowired
    private MusicVoteRepository musicVoteRepository;

    @Async
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        String houseId = (String)session.getAttributes().get("houseId");
        House house = houseContainer.get(houseId);
        if(house == null){
            house = houseContainer.getHouses().get(0);
            houseId = house.getId();
            session.getAttributes().put("houseId",houseId);
        }
        if (!session.isOpen()) return;
        sessionService.putSession(session,houseId);
        int size = musicBar.getSessions(houseId).size();
        log.info("Connection established: {}, ip: {}, and now online: {}", session.getId(), session.getAttributes().get("remoteAddress").toString(), size);
        Thread.sleep(500); // 等待 STOMP 握手
        if (!isCurrent(session, houseId)) return;
        sessionService.send(session, MessageType.NOTICE, Response.success((Object) null, "连接到服务器成功！"));

        // 1. send online
        Online online = new Online();
        online.setCount(musicBar.getSessions(houseId).size());
        sessionService.send(MessageType.ONLINE, Response.success(online),houseId);

        Object connectType = session.getAttributes().get("connectType");

        // 2. send playing
        Music playing = musicPlayingRepository.getPlaying(houseId);
        if(JusicProperties.HOUSE_DEFAULT_ID.equals(houseId) || (connectType != null && !"".equals((String)connectType))){
            if(house.getAnnounce() != null && house.getAnnounce().getContent() != null && !"".equals(house.getAnnounce().getContent().trim())){
                sessionService.send(session,MessageType.ANNOUNCEMENT, Response.success(house.getAnnounce(), "房间公告"));
            }else{
                sessionService.send(session,MessageType.ANNOUNCEMENT, Response.success("", "房间公告"));
            }
        }
        for (int attempt = 0; attempt < 8 && !isPlaying(playing); attempt++) {
            Thread.sleep(500);
            if (!isCurrent(session, houseId)) return;
            playing = musicPlayingRepository.getPlaying(houseId);
        }
        if (isPlaying(playing)) {
            musicService.updateMusicUrl(playing);
            if (!isCurrent(session, houseId)) return;
            playing.setIps(null);
            sessionService.send(session, MessageType.MUSIC, Response.success(playing, "正在播放"));
        }

        LinkedList<Music> pickList = musicService.getPickList(houseId);
        boolean good = Boolean.TRUE.equals(configService.getGoodModel(houseId));
        if (!isCurrent(session, houseId)) return;
        sessionService.send(session, MessageType.PICK, Response.success(pickList, good ? "goodlist" : "播放列表"));
    }

    private boolean isPlaying(Music track) {
        return track != null && track.getPushTime() != null && track.getDuration() != null
                && System.currentTimeMillis() - track.getPushTime() < track.getDuration();
    }

    private boolean isCurrent(WebSocketSession session, String houseId) {
        return session.isOpen() && houseId.equals(session.getAttributes().get("houseId"));
    }

    @Async
    public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
        String houseId = (String)session.getAttributes().get("houseId");
        sessionService.clearSession(session,houseId);
        int size = musicBar.getSessions(houseId).size();
        log.info("Connection closed: {}, and now online: {}", session.getId(), size);
        Online online = new Online();
        online.setCount(size);
        musicVoteRepository.remove(session.getId(),houseId);
        if(size != 0){
            sessionService.send(MessageType.ONLINE, Response.success(online, null),houseId);
        }else{
            House house  = houseContainer.get(houseId);
            if(!JusicProperties.HOUSE_DEFAULT_ID.equals(houseId) && house != null && (house.getEnableStatus() == null || !house.getEnableStatus()) ){
                houseContainer.destroy(houseId);
            }
        }
    }

}
