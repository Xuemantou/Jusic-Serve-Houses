package com.scoder.jusic.service.music;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.*;
import com.scoder.jusic.util.StringUtils;
import java.util.*;
import kong.unirest.HttpResponse;
import kong.unirest.Unirest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 按配置匹配备用音源中的同一首曲目。 */
@Service
@RequiredArgsConstructor
@Slf4j
class TrackFallbackService {
    private final JusicProperties jusicProperties;
    private final NeteaseAccountService account;
    private final TrackService tracks;

    /**
     * 默认歌单兜底：网易云这首没有播放地址时，按配置顺序去别的音源找原唱。
     *
     * @param wyId 网易云的歌曲 id
     * @return 找到且拿得到播放地址的 Music；没有可用兜底时返回 null
     */
    Music fallbackSourceMusic(String houseId, String wyId) {
        List<String> sources = jusicProperties.getFallbackSources();
        if (sources == null || sources.isEmpty()) {
            return null;
        }
        for (String raw : sources) {
            String source = raw == null ? "" : raw.trim();
            if (source.isEmpty() || "none".equalsIgnoreCase(source)) {
                continue;
            }
            try {
                Music music = null;
                if ("qq".equalsIgnoreCase(source)) {
                    music = this.fallbackToQQ(wyId);
                } else {
                    // 预留：以后接别的音源，在这里加分支即可
                    log.warn("未实现的默认歌单兜底音源: {}", source);
                }
                if (music != null && music.getUrl() != null && !"".equals(music.getUrl())) {
                    log.info("默认歌单无版权, 已改用 {} 音源: wy={} qq={} {} - {}",
                            source, wyId, music.getId(), music.getName(), music.getArtist());
                    return music;
                }
            } catch (Exception e) {
                log.warn("默认歌单兜底音源 {} 异常: wy={}, Exception: [{}]", source, wyId, e.getMessage());
            }
        }
        return null;
    }

    /**
     * 到 QQ 音乐找网易云无版权的那首歌。
     *
     * 用「歌名 + 歌手」搜 10 条，挑歌名相同、歌手对得上、时长正常（排除片段/试听）的
     * 那一条，宁可找不到也不随便拿第一条——QQ 搜索的第一条经常是翻唱或片段。
     */
    private Music fallbackToQQ(String wyId) {
        JSONObject meta = this.getWYTrackMeta(wyId);
        if (meta == null) {
            return null;
        }
        String name = meta.getString("name");
        String artist = meta.getString("artist");
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        HttpResponse<String> response = Unirest.get(jusicProperties.getMusicServeDomainQq()
                        + "/search?key=" + StringUtils.encodeString(name + " " + artist)
                        + "&pageNo=1&pageSize=10")
                .asString();
        if (response.getStatus() != 200) {
            return null;
        }
        JSONObject jsonObject = JSONObject.parseObject(response.getBody());
        if (!Integer.valueOf(100).equals(jsonObject.get("result"))) {
            return null;
        }
        JSONArray list = jsonObject.getJSONObject("data").getJSONArray("list");
        JSONObject hit = this.pickQqOriginal(list, name, artist);
        if (hit == null) {
            return null;
        }
        String songmid = hit.getString("songmid");
        return this.getQQTrack(songmid);
    }

    /**
     * 在 QQ 搜索结果里挑「原唱」。
     *
     * 优先精确匹配：歌名忽略空白与大小写后完全相等。没有精确命中时才退一步接受
     * 「原歌名 + 括号补充」（例如「说好不哭 (with 五月天阿信)」），并且把括号里带
     * 改编/DJ/独唱/片段之类的版本排除掉，避免拿翻唱或诡异版本顶替原曲。
     *
     * @return 命中的 QQ 曲目；没有合格条目返回 null
     */
    private JSONObject pickQqOriginal(JSONArray list, String name, String artist) {
        if (list == null || list.isEmpty()) {
            return null;
        }
        String expected = name.replaceAll("\\s+", "").toLowerCase();
        Set<String> artistParts = splitArtist(artist);
        JSONObject bestExact = null;
        long bestExactInterval = 0;
        JSONObject bestLoose = null;
        long bestLooseInterval = 0;
        for (int i = 0; i < list.size(); i++) {
            JSONObject item = list.getJSONObject(i);
            String songName = item.getString("songname");
            if (songName == null) {
                continue;
            }
            String normalized = songName.replaceAll("\\s+", "").toLowerCase();
            boolean exact = normalized.equals(expected);
            boolean loose = !exact && normalized.startsWith(expected + "(");
            if (!exact && !loose) {
                continue;
            }
            if (isBadQqTitle(songName)) {
                continue;
            }
            JSONArray singers = item.getJSONArray("singer");
            if (singers == null || !matchArtist(singers, artistParts)) {
                continue;
            }
            long interval = item.getLongValue("interval");
            if (interval < 60) {
                continue;
            }
            if (exact) {
                if (interval > bestExactInterval) {
                    bestExact = item;
                    bestExactInterval = interval;
                }
            } else if (interval > bestLooseInterval) {
                bestLoose = item;
                bestLooseInterval = interval;
            }
        }
        return bestExact != null ? bestExact : bestLoose;
    }

    private static final String[] BAD_QQ_TITLE_WORDS = {
            "片段", "伴奏", "纯音乐", "翻唱", "(Live)", "（Live）",
            "改编", "DJ", "dj", "慢四", "独唱", "钢琴版", "吉他版", "抖音", "加速", "降调", "版)", "版）"
    };

    private static boolean isBadQqTitle(String songName) {
        for (String word : BAD_QQ_TITLE_WORDS) {
            if (songName.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> splitArtist(String artist) {
        Set<String> parts = new HashSet<>();
        if (artist != null) {
            for (String p : artist.split("[&/,，]")) {
                if (!p.trim().isEmpty()) {
                    parts.add(p.trim());
                }
            }
        }
        return parts;
    }

    private static boolean matchArtist(JSONArray singers, Set<String> artistParts) {
        for (int i = 0; i < singers.size(); i++) {
            String singerName = singers.getJSONObject(i).getString("name");
            if (singerName == null) {
                continue;
            }
            for (String part : artistParts) {
                if (part.contains(singerName) || singerName.contains(part)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 按 QQ songmid 组装完整的 Music（含播放地址），不经过 getQQMusicById，
     * 避免它「QQ 取链失败→网易云兜底」的逻辑在无版权场景下又绕回一首放不了的歌。
     */
    private Music getQQTrack(String songmid) {
        HttpResponse<String> response = Unirest.get(jusicProperties.getMusicServeDomainQq() + "/song?songmid=" + songmid)
                .asString();
        if (response.getStatus() != 200) {
            return null;
        }
        JSONObject jsonObject = JSONObject.parseObject(response.getBody());
        if (!Integer.valueOf(100).equals(jsonObject.get("result"))) {
            return null;
        }
        JSONObject trackInfo = jsonObject.getJSONObject("data").getJSONObject("track_info");
        String url = tracks.getQQMusicUrl(songmid);
        if (url == null || url.isEmpty()) {
            // 常见原因：QQ 会员 cookie 过期（/song/urls 返回空 data），或这首在 QQ 也要 VIP
            log.warn("QQ 兜底命中但拿不到播放地址, 检查 QqCookie: songmid={}", songmid);
            return null;
        }
        Music music = new Music();
        music.setSource("qq");
        music.setId(songmid);
        music.setName(trackInfo.getString("name"));
        JSONArray singerArray = trackInfo.getJSONArray("singer");
        StringBuilder singerNames = new StringBuilder();
        if (singerArray != null) {
            for (int i = 0; i < singerArray.size(); i++) {
                if (i > 0) {
                    singerNames.append("&");
                }
                singerNames.append(singerArray.getJSONObject(i).getString("name"));
            }
        }
        music.setArtist(singerNames.toString());
        music.setUrl(url);
        music.setQuality("320k");
        long duration = trackInfo.getLongValue("interval") * 1000;
        music.setDuration(duration);
        JSONObject albumJSON = trackInfo.getJSONObject("album");
        if (albumJSON != null) {
            Album album = new Album();
            album.setId(albumJSON.getInteger("id"));
            album.setName(albumJSON.getString("name"));
            album.setArtist(music.getArtist());
            String albummid = albumJSON.getString("mid");
            String picture = "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + albummid + ".jpg";
            album.setPictureUrl(picture);
            music.setAlbum(album);
            music.setPictureUrl(picture);
        }
        JSONObject file = trackInfo.getJSONObject("file");
        if (file != null) {
            music.setMediaMid(file.getString("media_mid"));
        }
        try {
            music.setLyric(tracks.getQQLyrics(songmid));
        } catch (Exception e) {
            music.setLyric("");
        }
        log.info("QQ 兜底命中: {} - {} (songmid={})", music.getName(), music.getArtist(), songmid);
        return music;
    }

    /**
     * 取网易云曲目的歌名与歌手，供兜底搜索用（getWYMusicById 失败时拿不到这些）。
     */
    private JSONObject getWYTrackMeta(String wyId) {
        try {
            HttpResponse<String> response = Unirest.post(jusicProperties.getMusicServeDomain() + "/song/detail")
                    .queryString("ids", wyId)
                    .queryString("cookie", account.getCookie())
                    .asString();
            if (response.getStatus() != 200) {
                return null;
            }
            JSONObject jsonObject = JSONObject.parseObject(response.getBody());
            if (!Integer.valueOf(200).equals(jsonObject.get("code"))) {
                return null;
            }
            JSONArray songs = jsonObject.getJSONArray("songs");
            if (songs == null || songs.isEmpty()) {
                return null;
            }
            JSONObject song = songs.getJSONObject(0);
            JSONObject meta = new JSONObject();
            meta.put("name", song.getString("name"));
            JSONArray ar = song.getJSONArray("ar");
            StringBuilder artist = new StringBuilder();
            if (ar != null) {
                for (int i = 0; i < ar.size(); i++) {
                    if (i > 0) {
                        artist.append("&");
                    }
                    artist.append(ar.getJSONObject(i).getString("name"));
                }
            }
            meta.put("artist", artist.toString());
            return meta;
        } catch (Exception e) {
            log.warn("网易云曲目信息获取异常, 兜底跳过: wy={}, Exception: [{}]", wyId, e.getMessage());
            return null;
        }
    }
}
