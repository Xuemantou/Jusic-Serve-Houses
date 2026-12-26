package com.scoder.jusic.service.music;

import com.scoder.jusic.model.Music;
import com.scoder.jusic.repository.ConfigRepository;
import com.scoder.jusic.repository.MusicPlayingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 根据房间播放模式选择下一首，队列为空时再进入默认歌单轮播。 */
@Service
@RequiredArgsConstructor
public class PlaybackService {
    private final MusicPlayingRepository playing;
    private final ConfigRepository config;
    private final MusicQueueService queue;
    private final PlaylistRotationService rotation;
    private final TrackService tracks;

    public Music getPlaying(String houseId) {
        return playing.getPlaying(houseId);
    }

    public Music musicSwitch(String houseId) {
        Music current = getPlaying(houseId);
        Music next = select(houseId, current);
        if (next == null) return null;
        next.setIps(null);
        tracks.updateMusicUrl(next);
        return next;
    }

    private Music select(String houseId, Music current) {
        if (current != null && Boolean.TRUE.equals(config.getMusicCircleModel(houseId))) {
            return current;
        }
        boolean repeatList = Boolean.TRUE.equals(config.getListCircleModel(houseId));
        Music next = queue.takeNext(houseId, Boolean.TRUE.equals(config.getRandomModel(houseId)),
                repeatList ? current : null);
        if (next != null) return next;
        if (repeatList && current != null) return current;

        String lastId = current == null ? null : current.getId();
        if (lastId != null && "qq".equals(current.getSource())) lastId += "___qq";
        Music fallback = rotation.nextFromDefaultPlayList(houseId, lastId);
        if (fallback != null) {
            fallback.setPickTime(System.currentTimeMillis());
            fallback.setNickName("system");
        }
        return fallback;
    }
}
