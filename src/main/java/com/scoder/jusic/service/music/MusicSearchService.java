package com.scoder.jusic.service.music;

import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.common.page.Page;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.*;
import com.scoder.jusic.util.StringUtils;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** 按请求类型和音源分派搜索。 */
@Service
public class MusicSearchService {
    private final JusicProperties jusicProperties;
    @Qualifier("neteaseSearchProvider")
    private final MusicSearchProvider netease;
    @Qualifier("qqSearchProvider")
    private final MusicSearchProvider qq;
    @Qualifier("aiSearchProvider")
    private final MusicSearchProvider ai;

    @Autowired
    public MusicSearchService(JusicProperties jusicProperties,
            @Qualifier("neteaseSearchProvider") MusicSearchProvider netease,
            @Qualifier("qqSearchProvider") MusicSearchProvider qq,
            @Qualifier("aiSearchProvider") MusicSearchProvider ai) {
        this.jusicProperties = jusicProperties;
        this.netease = netease;
        this.qq = qq;
        this.ai = ai;
    }

    public HulkPage search(Music music, HulkPage page) {
        String source = music.getSource();
        String name = music.getName();
        if ("ai".equals(source)) {
            return ai.searchTracks(music, page);
        }
        if ("wydt".equals(source)) {
            return StringUtils.isDTMusicId(name)
                    ? netease.radioPrograms(name.substring(1), page)
                    : netease.searchRadioStations(music, page);
        }
        boolean useQq = "qq".equals(source);
        if ("*热歌榜".equals(name)) {
            return useQq ? qq.topTracks(page) : netease.playlistTracks(jusicProperties.getWyTopUrl(), page);
        }
        if (StringUtils.isGDMusicId(name)) {
            String id = name.substring(1);
            return useQq ? qq.playlistTracks(id, page) : netease.playlistTracks(id, page);
        }
        return useQq ? qq.searchTracks(music, page) : netease.searchTracks(music, page);
    }

    public Page<List<SongList>> search(SongList query, HulkPage page) {
        String source = query.getSource();
        String name = query.getName();
        if ("qq_user".equals(source) || "wy_user".equals(source) || "wy_userdj".equals(source)) {
            if (name == null || !StringUtils.isUserId(name)) {
                return page;
            }
            if ("wy_userdj".equals(source)) {
                return netease.userRadioStations(query, page);
            }
            return "qq_user".equals(source) ? qq.userPlaylists(query, page) : netease.userPlaylists(query, page);
        }
        boolean useQq = "qq".equals(source);
        if (name == null || name.isEmpty()) {
            return useQq ? qq.browsePlaylists(page) : netease.browsePlaylists(page);
        }
        return useQq ? qq.searchPlaylists(query, page) : netease.searchPlaylists(query, page);
    }

    public Page<List<MusicUser>> search(MusicUser query, HulkPage page) {
        // 现有用户搜索统一通过网易云接口查询。
        return netease.searchUsers(query, page);
    }
}
