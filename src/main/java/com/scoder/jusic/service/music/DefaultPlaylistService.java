package com.scoder.jusic.service.music;

import com.scoder.jusic.common.message.Response;
import com.scoder.jusic.model.MessageType;
import com.scoder.jusic.repository.MusicDefaultRepository;
import com.scoder.jusic.service.SessionService;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 管理每个房间的同步源、手动单曲和默认歌单差异更新。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DefaultPlaylistService {
    private final MusicDefaultRepository musicDefaultRepository;
    private final PlaylistSourceClient sourceClient;
    private final SessionService sessionService;
    // 手动操作和定时同步共用房间锁，防止旧快照在取消同步后写回。
    private final RoomLocks locks = new RoomLocks();

    public boolean clearDefaultPlayList(String houseId) {
        synchronized (locks.forHouse(houseId)) {
            musicDefaultRepository.destroyAll(houseId);
            return true;
        }
    }

    /**
     * 往默认歌单里加东西，同时把「来源」记下来，供定时同步用。
     *
     * - 传歌单 id：登记同步源，并保存这个源本次拉到的曲目快照
     * - 传 *歌曲id：作为管理员手动单曲，单独存一份，同步时永不删除
     *
     * @return 本次真正新加入歌单的曲目数
     */
    public Integer addDefaultPlayList(String houseId, String[] playlistIds, String source) {
        synchronized (locks.forHouse(houseId)) {
            if (playlistIds == null || (!"wy".equals(source) && !"qq".equals(source))) {
                return null;
            }
            for (String raw : playlistIds) {
                if (raw == null || raw.trim().isEmpty()) {
                    continue;
                }
                String id = raw.trim();
                if (id.startsWith("*")) {
                    String songId = id.substring(1).trim();
                    if (songId.isEmpty()) {
                        continue;
                    }
                    if ("qq".equals(source) && !songId.endsWith("___qq")) {
                        songId += "___qq";
                    }
                    musicDefaultRepository.addManual(new String[]{songId}, houseId);
                } else {
                    String[] list = "qq".equals(source) ? sourceClient.fetchQq(id) : sourceClient.fetchNetease(id);
                    if (list == null) {
                        // 拉取失败时不登记源，避免同步任务把失败当成「歌单被清空」
                        log.warn("默认歌单拉取失败, 暂不登记该同步源: {}", id);
                        continue;
                    }
                    String src = source + ":" + id;
                    musicDefaultRepository.replaceSourceMembers(houseId, src, list);
                    musicDefaultRepository.addSource(houseId, src);
                }
            }
            // 有同步源时才允许按来源快照做删除（老数据没有来源，不能因为一次添加就清空）
            boolean allowRemove = !musicDefaultRepository.sources(houseId).isEmpty();
            return this.reconcileDefaultPlaylist(houseId, allowRemove)[0];
        }
    }

    public int[] syncDefaultPlaylist(String houseId) {
        synchronized (locks.forHouse(houseId)) {
            Set<String> sources = musicDefaultRepository.sources(houseId);
            if (sources.isEmpty()) {
                return new int[]{0, 0};
            }
            StringBuilder errors = new StringBuilder();
            for (String source : sources) {
                String[] tracks = this.fetchDefaultPlaylistSource(source);
                if (tracks == null) {
                    log.warn("默认歌单同步失败: house={}, source={}", houseId, source);
                    if (errors.length() > 0) {
                        errors.append("；");
                    }
                    errors.append(source).append(" 拉取失败");
                    continue;
                }
                musicDefaultRepository.replaceSourceMembers(houseId, source, tracks);
            }
            int[] diff = this.reconcileDefaultPlaylist(houseId, true);
            musicDefaultRepository.setLastSync(houseId, System.currentTimeMillis(), errors.toString());
            if (diff[0] != 0 || diff[1] != 0) {
                log.info("默认歌单同步完成: house={}, 新增 {} 首, 移除 {} 首", houseId, diff[0], diff[1]);
                sessionService.send(MessageType.NOTICE, Response.success((Object) null,
                        "默认歌单已同步：新增 " + diff[0] + " 首，移除 " + diff[1] + " 首"), houseId);
            }
            return diff;
        }
    }

    /**
     * 把「同步源快照 ∪ 手动单曲」同步到默认歌单成员集合里。
     * 新增的曲目会自动加入本轮待播；被删除的曲目同时从本轮里摘掉。
     *
     * @param allowRemove false 时只新增不删除（同步源拉取失败、或还没有任何来源的老数据）
     * @return {新增数, 移除数}
     */
    private int[] reconcileDefaultPlaylist(String houseId, boolean allowRemove) {
        Set<String> desired = new HashSet<>();
        for (String src : musicDefaultRepository.sources(houseId)) {
            if (allowRemove && !musicDefaultRepository.hasSourceMembers(houseId, src)) {
                allowRemove = false;
            }
            desired.addAll(musicDefaultRepository.sourceMembers(houseId, src));
        }
        desired.addAll(musicDefaultRepository.manualMembers(houseId));

        Set<String> current = new HashSet<>(musicDefaultRepository.members(houseId));
        Set<String> toAdd = new HashSet<>(desired);
        toAdd.removeAll(current);
        if (!toAdd.isEmpty()) {
            musicDefaultRepository.add(toAdd.toArray(new String[0]), houseId);
        }
        int removed = 0;
        if (allowRemove) {
            Set<String> toRemove = new HashSet<>(current);
            toRemove.removeAll(desired);
            for (String id : toRemove) {
                musicDefaultRepository.remove(id, houseId);
                removed++;
            }
        }
        return new int[]{toAdd.size(), removed};
    }

    /**
     * 解析并拉取一个同步源（wy:歌单id / qq:歌单id）
     *
     * @return null 表示拉取失败（与「歌单真的空了」区分）
     */
    private String[] fetchDefaultPlaylistSource(String source) {
        int idx = source.indexOf(':');
        if (idx <= 0 || idx == source.length() - 1) {
            return null;
        }
        String type = source.substring(0, idx);
        String id = source.substring(idx + 1);
        if ("wy".equals(type)) {
            return sourceClient.fetchNetease(id);
        }
        if ("qq".equals(type)) {
            return sourceClient.fetchQq(id);
        }
        return null;
    }

    public Long playlistSize(String houseId) {
        return musicDefaultRepository.size(houseId);
    }

    public Map<String, Object> defaultPlaylistInfo(String houseId) {
        synchronized (locks.forHouse(houseId)) {
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("size", musicDefaultRepository.size(houseId));
            List<Map<String, Object>> sources = new ArrayList<>();
            for (String source : musicDefaultRepository.sources(houseId)) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("source", source);
                item.put("count", musicDefaultRepository.sourceMembers(houseId, source).size());
                sources.add(item);
            }
            info.put("sources", sources);
            info.put("manualCount", musicDefaultRepository.manualMembers(houseId).size());
            info.put("cycleRemaining", musicDefaultRepository.cycleSize(houseId));
            info.put("lastSync", musicDefaultRepository.getLastSync(houseId));
            info.put("lastError", musicDefaultRepository.getLastError(houseId));
            return info;
        }
    }

    public Integer removeDefaultPlaylistSource(String houseId, String source) {
        synchronized (locks.forHouse(houseId)) {
            if (source == null || source.trim().isEmpty()) {
                return 0;
            }
            if (!musicDefaultRepository.sources(houseId).contains(source.trim())) return 0;
            musicDefaultRepository.removeSource(houseId, source.trim());
            int[] diff = this.reconcileDefaultPlaylist(houseId, true);
            log.info("移除默认歌单同步源: house={}, source={}, 移除 {} 首", houseId, source, diff[1]);
            return diff[1];
        }
    }
}
