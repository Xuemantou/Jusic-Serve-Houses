package com.scoder.jusic.job;

import com.scoder.jusic.configuration.HouseContainer;
import com.scoder.jusic.model.House;
import com.scoder.jusic.service.MusicService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 默认歌单定时同步。
 *
 * <p>按房间登记的网易云/QQ 歌单源重新拉取曲目，与上次成功的快照做差异更新：
 * 新增的歌进房间、被删的歌出房间。任何一个源拉取失败时本轮都不会删除歌曲
 * （只做新增），避免接口抖动/歌单临时私密把房间歌单清空。</p>
 *
 * @author jusic
 */
@Component
@Slf4j
public class DefaultPlaylistSyncJob {

    @Autowired
    private MusicService musicService;
    @Autowired
    private HouseContainer houseContainer;

    @Scheduled(cron = "${jusic.default-playlist-sync-cron:0 */30 * * * ?}")
    public void syncAll() {
        for (House house : houseContainer.getHouses()) {
            try {
                // 没有配置同步源的房间会在 syncDefaultPlaylist 里直接返回，几乎没有开销
                musicService.syncDefaultPlaylist(house.getId());
            } catch (Exception e) {
                log.error("默认歌单同步异常: house={}, message={}", house.getId(), e.getMessage());
            }
        }
    }
}
