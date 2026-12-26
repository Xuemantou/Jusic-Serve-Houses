package com.scoder.jusic.controller;

import com.scoder.jusic.common.message.Response;
import com.scoder.jusic.configuration.HouseContainer;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.Chat;
import com.scoder.jusic.model.House;
import com.scoder.jusic.model.MessageType;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.service.ConfigService;
import com.scoder.jusic.service.SessionService;
import com.scoder.jusic.service.music.MusicQueueService;
import com.scoder.jusic.service.music.SkipVoteService;
import com.scoder.jusic.service.music.TrackService;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.SendTo;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Controller;

import java.util.LinkedList;

import static com.scoder.jusic.controller.MusicRequest.isAdmin;
import static org.springframework.util.StringUtils.hasText;

/** 播放队列、切歌投票及房间播放设置。 */
@Controller
@RequiredArgsConstructor
public class MusicController {
    private final HouseContainer houses;
    private final JusicProperties properties;
    private final MusicQueueService queue;
    private final TrackService tracks;
    private final SkipVoteService votes;
    private final SessionService sessions;
    private final ConfigService config;

    @MessageMapping("/music/pick")
    public void pick(Music music, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        chat(request, "点歌 " + music.getName());
        House house = houses.get(request.houseId);
        if (house == null) {
            request.reject("房间不存在");
            return;
        }
        long limit = Boolean.TRUE.equals(house.getEnableStatus())
                ? properties.getForeverlistSize() : properties.getPlaylistSize();
        if (queue.noDefaultPlaylistSize(request.houseId) >= limit) {
            request.reject("最多能点播" + limit + "首歌");
            return;
        }
        if (Boolean.FALSE.equals(config.getEnableSearch(request.houseId))) {
            String role = request.role();
            if (!isAdmin(role) && !role.contains("picker")) {
                request.reject("当前禁止点歌");
                return;
            }
        }

        Music pick = tracks.resolvePick(music);
        if (pick == null || !hasText(pick.getUrl()) || !hasText(pick.getId())) {
            request.broadcast(MessageType.NOTICE, Response.failure((Object) null, "点歌失败,暂无此音乐或须单独购买"));
            return;
        }
        // 取链期间房间可能已销毁，或者其他人的请求已占用最后一个名额。
        if (houses.get(request.houseId) != house) {
            request.reject("房间不存在");
            return;
        }
        switch (queue.enqueue(request.sessionId, pick, request.houseId, limit)) {
            case FULL:
                request.reject("最多能点播" + limit + "首歌");
                break;
            case BLOCKED:
                request.broadcast(MessageType.NOTICE, Response.failure((Object) null, "点歌失败, 音乐已被拉黑"));
                break;
            case DUPLICATE:
                request.broadcast(MessageType.NOTICE, Response.failure((Object) null, "点歌失败, 已在播放列表"));
                break;
            case ADDED:
                request.announce("点歌成功");
                if ("qq".equals(music.getSource()) && "wy".equals(pick.getSource())) {
                    request.broadcast(MessageType.NOTICE, Response.failure((Object) null,
                            "QQ 取链失败（多为 QQ 会员 cookie 失效），已改用网易云版本"));
                }
                broadcastQueue(request, "点歌列表");
                break;
        }
    }

    private void chat(MusicRequest request, String content) {
        Chat chat = new Chat();
        chat.setContent(content);
        chat.setNickName(sessions.getNickName(request.sessionId, request.houseId));
        chat.setSendTime(System.currentTimeMillis());
        chat.setSessionId(request.sessionId);
        request.broadcast(MessageType.CHAT, Response.success(chat));
    }

    private void broadcastQueue(MusicRequest request, String message) {
        request.broadcast(MessageType.PICK, Response.success(queue.getPickList(request.houseId), message));
    }

    @MessageMapping("/music/good/{musicId}")
    public void good(@DestinationVariable String musicId, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!Boolean.TRUE.equals(config.getGoodModel(request.houseId))) {
            request.confirm("当前不是点赞模式");
            return;
        }
        String ip = (String) accessor.getSessionAttributes().get("remoteAddress");
        MusicQueueService.LikeResult result = queue.like(musicId, ip, request.houseId);
        if (result == null) {
            request.confirm("点歌列表未发现此歌");
        } else if (!result.isAdded()) {
            request.confirm("已点赞过" + result.getName() + "，总票数" + result.getCount());
        } else {
            chat(request, result.getName() + "点赞数" + result.getCount());
            request.broadcast(MessageType.PICK, Response.success(result.getQueue(), "点歌列表"));
        }
    }

    @MessageMapping("/music/skip/vote")
    public void skip(StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        chat(request, "投票切歌");
        String role = request.role();
        if (isAdmin(role)) {
            config.setPushSwitch(true, request.houseId);
            request.announce("切歌成功");
            return;
        }
        if (Boolean.FALSE.equals(config.getEnableSwitch(request.houseId)) && !role.contains("voter")) {
            request.reject("禁止切歌");
            return;
        }
        int online = properties.getSessions(request.houseId).size();
        Long added = votes.vote(request.sessionId, request.houseId);
        long count = votes.getVoteCount(request.houseId);
        if (!Long.valueOf(1).equals(added)) {
            request.reject("你已经投过票了,当前状态：" + count + "/" + online);
            return;
        }
        request.announce(count + "/" + online + " 投票成功");
        if (count == 1 && !votes.passed(request.houseId, count, online)) {
            request.announce("有人希望切歌, 如果支持请发送“投票切歌”");
        }
    }

    @MessageMapping("/music/order")
    @SendTo("/topic/music/order")
    public Response<?> modifyPickOrder(LinkedList<Music> musicList, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!isAdmin(request.role())) return Response.failure((Object) null, "你没有权限");
        queue.modifyPickOrder(musicList, request.houseId);
        return Response.success(musicList, "调整成功");
    }

    @MessageMapping("/music/clear")
    public void clearPlayerList(StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        queue.clearPlayList(request.houseId);
        request.confirm("清空列表成功");
        broadcastQueue(request, "清空后的播放列表");
    }

    @MessageMapping("/music/delete")
    public void deletePickMusic(Music music, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        // 聊天指令将完整歌名放在 id 字段。普通用户的归属以连接身份为准。
        music.setName(music.getId());
        music.setSessionId(isAdmin(request.role()) ? null : request.sessionId);
        if (queue.deletePickMusic(music, request.houseId)) {
            request.confirm("删除成功");
            broadcastQueue(request, "删除后的播放列表");
        } else {
            request.reject("本人暂未点播此歌或请输入完整歌名");
        }
    }

    @MessageMapping("/music/top")
    public void topPickMusic(Music music, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        if (!queue.topPickMusic(music, request.houseId)) {
            request.reject("点歌列表未发现此歌");
            return;
        }
        request.confirm("置顶成功");
        broadcastQueue(request, "置顶后的播放列表");
    }

    @MessageMapping("/music/black")
    public void black(Music music, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        if (queue.black(music.getId(), request.houseId) > 0) request.confirm("音乐拉黑成功");
        else request.reject("音乐重复拉黑");
    }

    @MessageMapping("/music/unblack")
    public void unblack(Music music, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        if (queue.unblack(music.getId(), request.houseId) > 0) request.confirm("音乐漂白成功");
        else request.reject("音乐漂白异常, 可能不在黑名单中");
    }

    @MessageMapping("/music/blackmusic")
    public void blackmusic(StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        String blocked = queue.showBlackMusic(request.houseId);
        request.confirm(hasText(blocked) ? blocked : "暂无拉黑列表");
    }

    @MessageMapping("/music/volumn/{volumn}")
    public void voice(@DestinationVariable Double volumn, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        if (volumn == null || !Double.isFinite(volumn) || volumn < 0 || volumn > 100) {
            request.reject("音量在[0,100]区间");
            return;
        }
        request.confirm("调整音量成功");
        request.broadcast(MessageType.VOLUMN, Response.success(volumn, "调整后的音量"));
    }

    @MessageMapping("/music/vote/{voteRate}")
    public void voteRate(@DestinationVariable Float voteRate, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (voteRate == null || !(voteRate > 0 && voteRate <= 1)) {
            request.reject("投票率在(0,1]区间");
            return;
        }
        if (!request.requireAdmin()) return;
        config.setVoteRate(voteRate, request.houseId);
        request.announce("投票率被修改为" + voteRate);
    }

    @MessageMapping("/music/banswitch/{ban}")
    public void banswitch(@DestinationVariable boolean ban, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        config.setEnableSwitch(!ban, request.houseId);
        request.announce(ban ? "禁止切歌功能成功" : "启用切歌功能成功");
    }

    @MessageMapping("/music/banchoose/{ban}")
    public void banchoose(@DestinationVariable boolean ban, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        config.setEnableSearch(!ban, request.houseId);
        request.announce(ban ? "禁止点歌功能成功" : "启用点歌功能成功");
    }

    @MessageMapping("/music/goodmodel/{good}")
    public void goodModel(@DestinationVariable boolean good, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        config.setGoodModel(good, request.houseId);
        request.announce(good ? "进入点赞模式" : "退出点赞模式");
        request.broadcast(MessageType.GOODMODEL, Response.success(good ? "GOOD" : "EXITGOOD", "goodlist"));
    }

    @MessageMapping("/music/musiccirclemodel/{circle}")
    public void musicCircleModel(@DestinationVariable boolean circle, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        config.setMusicCircleModel(circle, request.houseId);
        config.setListCircleModel(false, request.houseId);
        request.announce(circle ? "进入单曲循环模式" : "退出单曲循环模式");
    }

    @MessageMapping("/music/musiclistmodel/{circle}")
    public void musicListModel(@DestinationVariable boolean circle, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        config.setListCircleModel(circle, request.houseId);
        config.setMusicCircleModel(false, request.houseId);
        request.announce(circle ? "进入列表循环模式" : "退出列表循环模式");
    }

    @MessageMapping("/music/randommodel/{random}")
    public void randomModel(@DestinationVariable boolean random, StompHeaderAccessor accessor) {
        MusicRequest request = new MusicRequest(sessions, accessor);
        if (!request.requireAdmin()) return;
        config.setRandomModel(random, request.houseId);
        request.announce(random ? "进入随机模式" : "退出随机模式");
    }
}
