package com.scoder.jusic.service.music;

import com.scoder.jusic.model.Music;
import com.scoder.jusic.repository.MusicDefaultRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 默认歌单轮播，跳过已删除或暂时不可用的曲目。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PlaylistRotationService {
    private final MusicDefaultRepository musicDefaultRepository;
    private final TrackService tracks;
    private final TrackFallbackService fallbackService;
    private final RoomLocks cycles = new RoomLocks();

    /**
     * 默认歌单一次推送最多尝试取几首（含被隔离/已删除的残留）
     */
    private static final int MAX_DEFAULT_PICK_ATTEMPTS = 8;

    /**
     * 默认歌单选歌：一轮之内每首只播一次。
     *
     * 顺序来自 Redis ZSET（本轮剩余待播），轮空后按当前成员重新洗牌；
     * 取不到播放地址的歌只做短期隔离（markBad），绝不从歌单里删除——
     * 房间歌单不会自动重建，删掉就真的再也播不到了。
     */
    public Music nextFromDefaultPlayList(String houseId, String lastPlayedId) {
        Long size = musicDefaultRepository.size(houseId);
        if (size == null || size == 0) {
            houseId = "";
        }
        for (int attempt = 0; attempt < MAX_DEFAULT_PICK_ATTEMPTS; attempt++) {
            String keyword;
            // 多个空房间同时使用公共歌单，取出与重建必须共用公共歌单的锁。
            synchronized (cycles.forHouse(houseId)) {
                keyword = nextDefaultKeyword(houseId, lastPlayedId);
            }
            if (keyword == null) {
                return null;
            }
            Music music = this.getDefaultMusic(keyword, houseId);
            if (music != null && music.getUrl() != null && !"".equals(music.getUrl())) {
                log.info("选歌列表为空, 已从默认列表中随机选择一首: {}", keyword);
                return music;
            }
            log.info("该歌曲url为空:{}", keyword);
            musicDefaultRepository.markBad(keyword, houseId);
        }
        return null;
    }

    /**
     * 从本轮待播里取出下一个可用的 keyword。
     * 跳过两类残留：已从歌单删除的、仍在隔离期内的。
     */
    private String nextDefaultKeyword(String houseId, String lastPlayedId) {
        Long size = musicDefaultRepository.size(houseId);
        if (size == null || size == 0) {
            return null;
        }
        // 最坏情况是整轮都是残留，弹完一轮再重建一轮
        long limit = size * 2 + 4;
        for (long i = 0; i < limit; i++) {
            String id = musicDefaultRepository.cyclePop(houseId);
            if (id == null) {
                musicDefaultRepository.cycleRefill(houseId, lastPlayedId);
                id = musicDefaultRepository.cyclePop(houseId);
                if (id == null) {
                    return null;
                }
            }
            if (!musicDefaultRepository.contains(id, houseId)) {
                continue;
            }
            if (musicDefaultRepository.isBad(id, houseId)) {
                continue;
            }
            return id;
        }
        return null;
    }

    private Music getDefaultMusic(String keyword, String houseId) {
        Music music;
        try {
            if (keyword.endsWith("___qq")) {
                // 这里不再叠加兜底，否则会在 QQ/网易之间来回跳。
                return tracks.getQQMusicById(keyword.substring(0, keyword.length() - 5), null);
            }
            music = tracks.getWYMusicById(keyword, null);
        } catch (Exception e) {
            log.error("默认歌单取歌异常: {}, Exception: [{}]", keyword, e.getMessage());
            return null;
        }
        if (music != null && music.getUrl() != null && !"".equals(music.getUrl())) {
            return music;
        }
        // 网易云取不到播放地址（基本就是无版权），试着到兜底音源找同一首歌。
        // 找不到就返回 null，交给调用方照旧隔离，不改变原有行为。
        Music fallback = fallbackService.fallbackSourceMusic(houseId, keyword);
        if (fallback != null) {
            return fallback;
        }
        return music;
    }
}
