package com.scoder.jusic.service.music;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.*;
import com.scoder.jusic.service.MailService;
import com.scoder.jusic.util.QQTrackUrlReq2;
import com.scoder.jusic.util.StringUtils;
import java.util.*;
import java.util.stream.Collectors;
import kong.unirest.HttpResponse;
import kong.unirest.Unirest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 查询曲目信息、歌词和播放地址，刷新过期链接。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TrackService {
    private final JusicProperties jusicProperties;
    private final NeteaseAccountService account;
    private final QQTrackUrlReq2 qqTrackUrlReq2;
    private final MailService mailService;

    /**
     * 网易 cookie 失效告警限流：上次告警的时间戳（毫秒）
     */
    private static final java.util.concurrent.atomic.AtomicLong LAST_TRIAL_WARN =
            new java.util.concurrent.atomic.AtomicLong(0L);
    /**
     * 同一失效状态的最小告警间隔：1 小时
     */
    private static final long TRIAL_WARN_INTERVAL = 3600_000L;
    public void updateMusicUrl(Music result){
        // 防止选歌的时间超过音乐链接的有效时长
        if (!"ai".equals(result.getSource()) && result.getPickTime() + jusicProperties.getMusicExpireTime() <= System.currentTimeMillis()) {
            String musicUrl;
            if("qq".equals(result.getSource())){
                musicUrl = this.getQQMusicUrl(result.getId());
            }else{
                musicUrl = this.getMusicUrl(result.getId(),result.getQuality());
            }
            if (Objects.nonNull(musicUrl)) {
                result.setUrl(musicUrl);
                result.setPickTime(System.currentTimeMillis());
                log.info("音乐链接已超时, 已更新链接");
            } else {
                log.info("音乐链接更新失败, 接下来客户端音乐链接可能会失效, 请检查音乐服务");
            }
        }
    }

    /**
     * 获取音乐
     * </p>
     * 外链, 歌词, 艺人, 专辑, 专辑图片, 时长
     *
     * @param keyword 音乐关键字 | 网易云音乐 id
     * @return 音乐信息
     */
    public Music getMusic(String keyword) {
        HttpResponse<String> response = null;
        Music music = null;

        Integer failCount = 0;

        while (failCount < jusicProperties.getRetryCount()) {
            try {
                response = Unirest.get(jusicProperties.getMusicServeDomain() + "/netease/song/" + keyword)
                        .asString();

                if (response.getStatus() != 200) {
                    failCount++;
                } else {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
                    if (jsonObject.get("code").equals(1)) {
                        music = JSONObject.parseObject(jsonObject.get("data").toString(), Music.class);
                        break;
                    }else{
                        return null;
                    }
                }
            } catch (Exception e) {
                failCount++;
                log.error("音乐获取异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
        }

        return music;
    }

    public Music getQQMusic(Music music){
        Music pick = null;
        if(music.getName() != null){
            if(StringUtils.isQQMusicId(music.getName())){
                pick = this.getQQMusicById(music.getName(),music.getQuality());
            }else{
                pick = this.getQQMusicByName(music);
            }
        }
        return pick;
    }
    public Music getWYMusic(Music music){
        Music pick = null;
        if(music.getName() != null){
            if(StringUtils.isWYMusicId(music.getName())){
                pick = this.getWYMusicById(music.getName(),music.getQuality());
            }else{
                pick = this.getWYMusicByName(music);
            }
        }
        return pick;
    }

    private Music getQQMusicByName(Music pick) {
        HttpResponse<String> response = null;
        Music music = null;

        Integer failCount = 0;
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/search?key=")
                .append(StringUtils.encodeString(pick.getName()))
                .append("&pageNo=").append(1)
                .append("&pageSize=").append(1);
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                response = Unirest.get(url.toString())
                        .asString();

                if (response.getStatus() != 200) {
                    failCount++;
                } else {

                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
                    if (jsonObject.get("result").equals(100)) {
                        JSONArray data = jsonObject.getJSONObject("data").getJSONArray("list");
                        JSONObject singleObject = data.getJSONObject(0);
                        String songmid = singleObject.getString("songmid");
                        music = getQQMusicById(songmid,pick.getQuality());
                        return music;
                    }else{
                        return null;
                    }
                }
            } catch (Exception e) {
                failCount++;
                log.error("音乐获取异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
        }

        return music;
    }

    /**
     * 从网易云搜索结果里挑最像原唱的一条。
     *
     * 调用方给的关键词可能是「歌名 歌手」（QQ 取链失败退到网易云时就是这种写法），
     * 但网易云 limit=1 的头条经常是翻唱 —— 所以多取几条，优先选歌手名对得上的那条。
     */
    private JSONObject matchOriginSong(JSONArray songs, String keyword) {
        JSONObject first = songs.getJSONObject(0);
        String[] words = keyword.trim().split("\\s+");
        if (words.length < 2) {
            return first;
        }
        for (int i = 0; i < songs.size(); i++) {
            JSONObject song = songs.getJSONObject(i);
            JSONArray artists = song.getJSONArray("ar");
            if (artists == null) {
                continue;
            }
            StringBuilder names = new StringBuilder();
            for (int j = 0; j < artists.size(); j++) {
                names.append(artists.getJSONObject(j).getString("name"));
            }
            for (int j = 1; j < words.length; j++) {
                if (words[j].length() > 0 && names.indexOf(words[j]) >= 0) {
                    return song;
                }
            }
        }
        return first;
    }

    private Music getWYMusicByName(Music pick) {
        HttpResponse<String> response = null;
        Music music = null;
        Integer failCount = 0;
        String cookie = account.getCookie();
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = account.getCookie();
                }
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/search").queryString("limit",10).queryString("offset",0).queryString("keywords",pick.getName()).queryString("cookie",cookie)
                        .asString();

                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
                    if (jsonObject.get("code").equals(200)) {
                        JSONObject result = jsonObject.getJSONObject("result");
                        if(result.getInteger("songCount") > 0){
                            JSONObject data = this.matchOriginSong(result.getJSONArray("songs"), pick.getName());
                            String id = data.getString("id");
                            music = getWYMusicById(id,pick.getQuality());
                            return music;
                        }
                    }
                }
            } catch (Exception e) {
                log.error("音乐获取异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
            failCount++;
        }

        return music;
    }

    public Music getAIMusic(String id) {
        Music music = null;
        String listStr = null;
        try {
            listStr = Unirest.get(jusicProperties.getAiUrl()).asString().getBody();
        } catch (Exception e) {
            log.error("访问ai播放列表失败，message:[{}]",e.getMessage());
        }
        if(listStr == null || "".equals(listStr)) {
            return null;
        }
        JSONObject result = JSONObject.parseObject(listStr);
        Integer virTotal = result.getInteger("num_total_results");
        if(virTotal == null || virTotal < 1){
            return null;
        }
        JSONArray musicList = result.getJSONArray("playlists");
        JSONArray mergedPlaylistClips = musicList.stream()
                .flatMap(obj -> ((JSONObject) obj).getJSONArray("playlist_clips").stream())
                .collect(Collectors.toCollection(JSONArray::new));
        JSONObject data = null;
        for(int i = 0; i < mergedPlaylistClips.size(); i++){
            JSONObject temp = mergedPlaylistClips.getJSONObject(i).getJSONObject("clip");
            if(temp.getString("id").equals(id)){
                data = temp;
            }
        }
        if(data == null){
            return null;
        }
        music = new Music();
        music.setSource("ai");
        String songId = data.getString("id");
        music.setId(songId);
        JSONObject metaData = data.getJSONObject("metadata");
        String lyrics = metaData.getString("prompt");
        music.setLyric(lyrics);
        String name = data.getString("title");
        music.setName(name);
        String singerNames = data.getString("display_name");
        music.setArtist(singerNames);
        String url = data.getString("audio_url");
        music.setUrl(url);
        Double durationDouble = metaData.getDouble("duration");
        durationDouble = durationDouble*1000;
        long duration = durationDouble.longValue();
        music.setDuration(duration);
        Album album = new Album();
        album.setId(0);
        album.setName(music.getName());
        album.setArtist(singerNames);
        album.setPictureUrl(data.getString("image_url"));
        music.setAlbum(album);
        music.setPictureUrl(data.getString("image_url"));
        return music;
    }

    String getQQLyrics(String id){
        HttpResponse<String> response = null;
        Integer failCount = 0;

        while (failCount < jusicProperties.getRetryCount()) {
            try {

                response = Unirest.get(jusicProperties.getMusicServeDomainQq() + "/lyric?songmid=" + id)
                        .asString();

                if (response.getStatus() != 200) {
                    failCount++;
                } else {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
                    if (jsonObject.get("result").equals(100)) {
                        JSONObject data = jsonObject.getJSONObject("data");
                        return data.getString("lyric");
                    }else{
                        return null;
                    }
                }
            } catch (Exception e) {
                failCount++;
                log.error("qq音乐获取歌词异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
        }

        return "";
    }
    private String getWYLyrics(String id){
        HttpResponse<String> response = null;
        Integer failCount = 0;
        String cookie = account.getCookie();
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = account.getCookie();
                }
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/lyric").queryString("id",id).queryString("cookie",cookie)
                        .asString();

                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
                    if (jsonObject.get("code").equals(200)) {
                        JSONObject data = jsonObject.getJSONObject("lrc");
                        return data.getString("lyric");
                    }
                }
            } catch (Exception e) {
                log.error("网易音乐获取歌词异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
            failCount++;
        }

        return "";
    }

    public Music getQQMusicById(String id,String quality) {
        HttpResponse<String> response = null;
        Music music = null;

        Integer failCount = 0;

        while (failCount < jusicProperties.getRetryCount()) {
            try {
                response = Unirest.get(jusicProperties.getMusicServeDomainQq() + "/song?songmid=" + id)
                        .asString();

                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
                    if (jsonObject.get("result").equals(100)) {
                        JSONObject data = jsonObject.getJSONObject("data");
                        music = new Music();
                        music.setSource("qq");
                        music.setId(id);
                        String lyrics = getQQLyrics(id);
                        music.setLyric(lyrics);
                        JSONObject trackInfoJSON = data.getJSONObject("track_info");
                        String name = trackInfoJSON.getString("name");
                        music.setName(name);
                        JSONArray singerArray = trackInfoJSON.getJSONArray("singer");
                        int singerSize = singerArray.size();
                        String singerNames = "";
                        for(int j = 0; j < singerSize; j++){
                            singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                        }
                        if(singerNames.endsWith("&")){
                            singerNames = singerNames.substring(0,singerNames.length()-1);
                        }
                        music.setArtist(singerNames);
                        Album album = new Album();
                        JSONObject albumJSON = trackInfoJSON.getJSONObject("album");
                        Integer albumid = albumJSON.getInteger("id");
                        album.setId(albumid);
                        String albumname = albumJSON.getString("name");
                        album.setName(albumname);
                        album.setArtist(singerNames);
                        String albummid = albumJSON.getString("mid");
                        album.setPictureUrl("https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                        music.setAlbum(album);
                        music.setPictureUrl("https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                        String mediaMid = trackInfoJSON.getJSONObject("file").getString("media_mid");
                        music.setMediaMid(mediaMid);
                        long duration = trackInfoJSON.getLong("interval")*1000;
                        music.setDuration(duration);

                        // 优先走 QQ 官方取链（Node API /song/urls，依赖容器内有效的 QQ 会员 cookie）
                        String url = this.getQQMusicUrl(id);
                        if(url == null){
                            // 这里必须把整个对象都换成网易云的：只换 url 会出现「界面显示 QQ 原版、
                            // 实际播放的却是网易云另一首」的表里不一。
                            // 搜索词带上歌手名，否则 limit=1 的头条常常是翻唱。
                            Music keyword = new Music();
                            keyword.setName(music.getName()+" "+music.getArtist());
                            keyword.setQuality(quality);
                            Music wyMusic = this.getWYMusicByName(keyword);
                            if(wyMusic != null){
                                log.info("QQ 取链失败, 已改用网易云版本: {} - {}", wyMusic.getName(), wyMusic.getArtist());
                                return wyMusic;
                            }
                        }
                        if(url == null){
                            failCount++;
                            music = null;
                            continue;
                        }
                        music.setQuality(quality);
                        music.setUrl(url);
                        return music;
                    }
                }
            } catch (Exception e) {
                log.error("音乐获取异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
            failCount++;
        }

        return music;
    }

    public Music getWYMusicById(String id,String quality) {
        HttpResponse<String> response = null;
        Music music = null;

        Integer failCount = 0;
        String cookie = account.getCookie();
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = account.getCookie();
                }
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/song/detail").queryString("ids",id).queryString("cookie",cookie)
                        .asString();
                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
                    if (jsonObject.get("code").equals(200)) {
                        JSONArray songs = jsonObject.getJSONArray("songs");
                        JSONObject song = songs.getJSONObject(0);
                        music = new Music();
                        music.setSource("wy");
                        music.setId(id);
                        String lyrics = getWYLyrics(id);
                        music.setLyric(lyrics);
                        String name = song.getString("name");
                        music.setName(name);
                        JSONArray singerArray = song.getJSONArray("ar");
                        int singerSize = singerArray.size();
                        String singerNames = "";
                        for(int j = 0; j < singerSize; j++){
                            singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                        }
                        if(singerNames.endsWith("&")){
                            singerNames = singerNames.substring(0,singerNames.length()-1);
                        }
                        music.setArtist(singerNames);
                        String url = getMusicUrl(id,quality);

                        long duration = song.getLong("dt");
                        if(url == null){
                            failCount++;
                            music = null;
                            continue;
                        }
                        music.setUrl(url);
                        music.setDuration(duration);
                        Album album = new Album();
                        JSONObject albumJSON = song.getJSONObject("al");
                        Integer albumid = albumJSON.getInteger("id");
                        album.setId(albumid);
                        String albumname = albumJSON.getString("name");
                        album.setName(albumname);
                        album.setArtist(singerNames);
                        album.setPictureUrl(albumJSON.getString("picUrl"));
                        music.setAlbum(album);
                        music.setPictureUrl(album.getPictureUrl());
                        music.setQuality(quality);
                        return music;
                    }
                }
            } catch (Exception e) {
                log.error("音乐获取异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
            failCount++;
        }

        return music;
    }

    public Music getWYDTMusicById(String id,String quality) {
        HttpResponse<String> response = null;
        Music music = null;

        Integer failCount = 0;
        String cookie = account.getCookie();
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = account.getCookie();
                }
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/dj/program/detail").queryString("id",id).queryString("cookie",cookie)
                        .asString();
                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
                    if (jsonObject.get("code").equals(200)) {
                        JSONObject song = jsonObject.getJSONObject("program");
                        String id2 = song.getJSONObject("mainSong").getString("id");
                        music = new Music();
                        music.setSource("wydt");
                        music.setId(id);
                        String lyrics = "";//getWYLyrics(id);
                        music.setLyric(lyrics);
                        String name = song.getString("name");
                        music.setName(name);
                        JSONObject mainSongObject = song.getJSONObject("mainSong");
                        JSONObject djObject = song.getJSONObject("dj");
                        String singerNames = djObject.getString("nickname");
                        music.setArtist(singerNames);
                        String url = getMusicUrl(id2,quality);

                        long duration = song.getLong("duration");
                        music.setUrl(url);
                        music.setDuration(duration);
                        Album album = new Album();
                        JSONObject albumJSON = mainSongObject.getJSONObject("album");
                        Integer albumid = albumJSON.getInteger("id");
                        album.setId(albumid);
                        String albumname = albumJSON.getString("name");
                        album.setName(albumname);
                        album.setArtist(singerNames);
                        album.setPictureUrl(albumJSON.getString("picUrl"));
                        music.setAlbum(album);
                        music.setPictureUrl(song.getString("coverUrl"));
                        return music;
                    }
                }
            } catch (Exception e) {
                log.error("音乐获取异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
            failCount++;
        }

        return music;
    }

    public String getMusicUrl(String musicId,String quality) {
        HttpResponse<String> response = null;
        String result = null;
        int br = 999000;
        if("320000".equals(quality) || "320k".equals(quality)  || quality == null){
            br = 320000;
        }
        Integer failCount = 0;
        String cookie = account.getCookie();
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = account.getCookie();
                }
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/song/url").queryString("br",br).queryString("id",musicId).queryString("cookie",cookie)
                        .asString();

                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
                    if (jsonObject.get("code").equals(200)) {
                        JSONObject data = jsonObject.getJSONArray("data").getJSONObject(0);
                        // 网易对无有效登录态的取链请求不报错，而是返回 30 秒试听片段，
                        // 这里主动检测并告警，避免"会员失效"被静默当成正常歌曲推给用户
                        if (data.get("freeTrialInfo") != null) {
                            this.warnNeteaseTrial(musicId);
                        }
                        result = data.getString("url");
                        return result;
                    }
                }
            } catch (Exception e) {
                log.error("音乐链接获取异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
            failCount++;
        }

        return result;
    }

    /**
     * 网易 cookie / 会员权限失效告警。
     * <p>
     * 网易对无有效登录态的取链请求不会报错，而是返回 30 秒试听片段
     * （data[0].freeTrialInfo 非空）。若不主动检测，对外表现只是"歌能放但很短"，
     * 极难发现。这里检测到后推送 Server 酱告警。
     * <p>
     * 同一失效状态 1 小时内最多告警一次，避免每首歌都推送刷屏。
     */
    private void warnNeteaseTrial(String musicId) {
        long now = System.currentTimeMillis();
        long last = LAST_TRIAL_WARN.get();
        if (now - last < TRIAL_WARN_INTERVAL) {
            return;
        }
        if (!LAST_TRIAL_WARN.compareAndSet(last, now)) {
            return;
        }
        log.error("⚠️ 网易返回 30 秒试听片段，NETEASE_COOKIE 可能已失效！musicId={}", musicId);
        try {
            boolean ok = mailService.sendServerJ(
                    "点歌房告警：网易 cookie 可能已失效",
                    "网易取链返回的是 30 秒试听片段，说明 NETEASE_COOKIE 已失效或会员权限不足。\n"
                            + "触发歌曲 musicId：" + musicId + "\n"
                            + "处理方式：重新抓取 MUSIC_U，调用 /netease/setCookiePost 灌入。");
            log.error("网易失效告警推送{}", ok ? "成功" : "失败");
        } catch (Exception e) {
            log.error("网易失效告警推送异常: {}", e.getMessage());
        }
    }

    public String getQQMusicUrl(String musicId) {
        HttpResponse<String> response = null;
        String result = null;
        try{
            response = Unirest.get(jusicProperties.getMusicServeDomainQq() + "/song/urls?id="+musicId)
                    .asString();
            JSONObject jsonObject = JSONObject.parseObject(response.getBody());
            if (response.getStatus() == 200 && jsonObject.get("result").equals(100)) {
                return jsonObject.getJSONObject("data").getString(musicId);
            }
        }catch(Exception exception){
            log.error("qq音乐链接获取异常, 请检查音乐服务; Exception: [{}]", exception.getMessage());
        }
        return result;
    }
    public String getQQMusicUrl(String musicId,String mediaMid,String quality) {
        String result = null;
        if(quality == null){
            quality = "320k";
        }
        try{
            result = qqTrackUrlReq2.getTrackUrl(musicId,mediaMid,quality);
        }catch(Exception exception){
            log.error("qq音乐链接获取异常, 请检查音乐服务; Exception: [{}]", exception.getMessage());
        }
        return result;
    }
}
