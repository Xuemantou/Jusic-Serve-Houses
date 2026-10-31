package com.scoder.jusic.service.imp;

import cn.hutool.core.util.ReUtil;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.common.message.Response;
import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.common.page.Page;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.*;
import com.scoder.jusic.repository.*;
import com.scoder.jusic.service.MailService;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.SessionService;
import com.scoder.jusic.util.NeteaseMusicLoginRefresher;
import com.scoder.jusic.util.QQTrackUrlReq2;
import com.scoder.jusic.util.StringUtils;
import kong.unirest.HttpResponse;
import kong.unirest.Unirest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ResourceLoader;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.util.*;
import java.util.stream.Collectors;

/**
 * @author H
 */
@Service
@Slf4j
public class MusicServiceImpl implements MusicService {

    public static String NETEASE_COOKIE = "";

    /**
     * 网易 cookie 失效告警限流：上次告警的时间戳（毫秒）
     */
    private static final java.util.concurrent.atomic.AtomicLong LAST_TRIAL_WARN =
            new java.util.concurrent.atomic.AtomicLong(0L);
    /**
     * 同一失效状态的最小告警间隔：1 小时
     */
    private static final long TRIAL_WARN_INTERVAL = 3600_000L;
    /**
     * 默认歌单一次推送最多尝试取几首（含被隔离/已删除的残留）
     */
    private static final int MAX_DEFAULT_PICK_ATTEMPTS = 8;

    @Autowired
    private JusicProperties jusicProperties;
    @Autowired
    private MusicPickRepository musicPickRepository;
    @Autowired
    private MusicDefaultRepository musicDefaultRepository;
    @Autowired
    private MusicPlayingRepository musicPlayingRepository;
    @Autowired
    private MusicVoteRepository musicVoteRepository;
    @Autowired
    private SessionRepository sessionRepository;
    @Autowired
    private MusicBlackRepository musicBlackRepository;
    @Autowired
    private ConfigRepository configRepository;

    @Autowired
    private ResourceLoader resourceLoader;

    @Autowired
    private QQTrackUrlReq2 qqTrackUrlReq2;

    @Autowired
    private RetainKeyRepository retainKeyRepository;
    @Autowired
    private MailService mailService;
    @Autowired
    private SessionService sessionService;
    /**
     * 把音乐放进点歌列表
     */
    @Override
    public Music toPick(String sessionId, Music music,String houseId,String source) {
        music.setSessionId(sessionId);
        music.setPickTime(System.currentTimeMillis());
        music.setSource(source);
        User user = sessionRepository.getSession(sessionId,houseId);
        music.setNickName(user==null?"":user.getNickName());
        musicPickRepository.leftPush(music,houseId);
        log.info("点歌成功, 音乐: {}, 已放入点歌列表", music.getName());
        return music;
    }

    @Override
    public Music toPick(Music music,String houseId) {
        musicPickRepository.leftPush(music,houseId);
        log.info("点歌成功, 音乐: {}, 已放入点歌列表", music.getName());
        return music;
    }

    /**
     * 音乐切换
     *
     * @return -
     */
    @Override
    public Music musicSwitch(String houseId) {
        Music result = musicPlayingRepository.getPlaying(houseId);
        // 重建一轮时用它避免「刚播完又第一个播」
        String lastPlayedId = result == null ? null : result.getId();
        Boolean musicCircle = configRepository.getMusicCircleModel(houseId);
        Boolean listCircle = configRepository.getListCircleModel(houseId);
        if(musicCircle != null && musicCircle && result != null){
                result.setIps(new HashSet<>());
//                result.setPickTime(System.currentTimeMillis());
//                musicPlayingRepository.leftPush(result,houseId);
        }else if (musicPickRepository.size(houseId) < 1) {

            if(result != null && listCircle != null && listCircle){
                result.setIps(new HashSet<>());
//                result.setPickTime(System.currentTimeMillis());
//                musicPlayingRepository.leftPush(result,houseId);
            }else{
                String defaultPlayListHouse = houseId;
                if(musicDefaultRepository.size(houseId) == 0){
                    defaultPlayListHouse = "";
                }
                result = this.nextFromDefaultPlayList(defaultPlayListHouse, lastPlayedId);
                if(result == null){
                    // 原实现在这里兜底到李志歌单（lizhimusic.json 里的直链，不依赖任何音乐平台 API，
                    // 所以总能播出声音）。该歌单已随「禁歌」音源一并移除，这里改为放弃本轮：
                    // 返回 null 让调用方跳过这次推送，而不是硬推一首放不出声的歌。
                    // 注意 musicSwitch 的调用方（MusicJob.processHouse）必须容忍 null，已同步处理。
                    log.info("默认列表中的歌曲均无法播放，本轮不推送");
                    return null;
                }
                result.setPickTime(System.currentTimeMillis());
                result.setNickName("system");
//            musicPickRepository.leftPush(result,houseId);
//                musicPlayingRepository.leftPush(result,houseId);
            }

        }else{
            Music listFirst;
            Boolean randomModel = configRepository.getRandomModel(houseId);
            if(randomModel == null || !randomModel) {
                listFirst = musicPlayingRepository.pickToPlaying(houseId);
            }else{
                listFirst = musicPlayingRepository.randomToPlaying(houseId);
            }

            listFirst.setIps(null);
            if(result != null && listCircle != null && listCircle){
//                result.setPickTime(System.currentTimeMillis());
                result.setTopTime(null);
                result.setIps(new HashSet<>());
                toPick(result,houseId);
            }
            result = listFirst;
        }
        if (result == null) {
            return null;
        }
        updateMusicUrl(result);
//        musicPlayingRepository.keepTheOne(houseId);

        return result;
    }

    /**
     * 默认歌单选歌：一轮之内每首只播一次。
     *
     * 顺序来自 Redis ZSET（本轮剩余待播），轮空后按当前成员重新洗牌；
     * 取不到播放地址的歌只做短期隔离（markBad），绝不从歌单里删除——
     * 房间歌单不会自动重建，删掉就真的再也播不到了。
     */
    private Music nextFromDefaultPlayList(String houseId, String lastPlayedId) {
        for (int attempt = 0; attempt < MAX_DEFAULT_PICK_ATTEMPTS; attempt++) {
            String keyword = this.nextDefaultKeyword(houseId, lastPlayedId);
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
                // QQ 来源的曲目：getQQMusicById 本身已经会在取链失败时退到网易云同名版本，
                // 这里不再叠加兜底，否则会在 QQ/网易之间来回跳。
                return this.getQQMusicById(keyword.substring(0, keyword.length() - 5), null);
            }
            music = this.getWYMusicById(keyword, null);
        } catch (Exception e) {
            log.error("默认歌单取歌异常: {}, Exception: [{}]", keyword, e.getMessage());
            return null;
        }
        if (music != null && music.getUrl() != null && !"".equals(music.getUrl())) {
            return music;
        }
        // 网易云取不到播放地址（基本就是无版权），试着到兜底音源找同一首歌。
        // 找不到就返回 null，交给调用方照旧隔离，不改变原有行为。
        Music fallback = this.fallbackSourceMusic(houseId, keyword);
        if (fallback != null) {
            return fallback;
        }
        return music;
    }

    /**
     * 默认歌单兜底：网易云这首没有播放地址时，按配置顺序去别的音源找原唱。
     *
     * @param wyId 网易云的歌曲 id
     * @return 找到且拿得到播放地址的 Music；没有可用兜底时返回 null
     */
    private Music fallbackSourceMusic(String houseId, String wyId) {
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
        String url = this.getQQMusicUrl(songmid);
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
            music.setLyric(this.getQQLyrics(songmid));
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
                    .queryString("cookie", NETEASE_COOKIE)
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

    @Override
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

//    @Scheduled(fixedRate = 3600000)//表示每隔1小时
//    @Scheduled(cron = "0 0 * * * ?")//每个整点
    public void netEaseAutoLogin(){
        if(jusicProperties.getWyAccount().indexOf("@") != -1){
            this.netEaseLoginByEmail(jusicProperties.getWyAccount(),jusicProperties.getWyPassword(),null);
        }else{
            this.netEaseLoginByPhone(jusicProperties.getWyAccount(),jusicProperties.getWyPassword(),null,null);
        }
    }

    //24小时
    @Scheduled(fixedRate = 86400000)
    public void neteaseRefreshCookie(){
            RetainKey retainKey = retainKeyRepository.getRetainKey(jusicProperties.getWyAccount());
            if(retainKey != null && !org.springframework.util.StringUtils.isEmpty(retainKey.getNeteaseCookie())){
                String tempCookie = ReUtil.get("MUSIC_U=(.*?);", retainKey.getNeteaseCookie(), 0);
                if(!org.springframework.util.StringUtils.isEmpty(tempCookie)){
                    NETEASE_COOKIE = tempCookie;
                }
                // 刷新登录态，并把网易返回的新 cookie 回写，否则这次刷新等于白做
                String newCookie = NeteaseMusicLoginRefresher.refresh(retainKey.getNeteaseCookie());
                if(!org.springframework.util.StringUtils.isEmpty(newCookie)){
                    retainKey.setNeteaseCookie(newCookie);
                    retainKeyRepository.updateRetainKey(retainKey);
                    String refreshed = ReUtil.get("MUSIC_U=(.*?);", newCookie, 0);
                    if(!org.springframework.util.StringUtils.isEmpty(refreshed)){
                        NETEASE_COOKIE = refreshed;
                    }
                    log.info("网易 cookie 已刷新并回写 Redis");
                }else{
                    // 没拿到新 cookie 不一定代表失效（MUSIC_U 通常长期不变），
                    // 真正的失效由取歌时的 freeTrialInfo 检测兜底告警
                    log.warn("网易 cookie 刷新未返回新 cookie，留意试听告警");
                }
            }
    }

    @Override
    public String netEaseLoginByPhone(String phone, String pwd, String md5Pwd, String countryCode) {
        HttpResponse<String> response = null;
        Integer failCount = 0;

        while (failCount < jusicProperties.getRetryCount()) {
            try {
//                Unirest.setTimeouts(10000,15000);
                String params = "?phone="+phone;
                if(md5Pwd != null){
                    params += "&md5_password="+md5Pwd;
                }
                if(pwd != null){
                    params += "&password="+pwd;
                }
                if(countryCode != null){
                    params += "&countrycode="+countryCode;
                }
                response = Unirest.get(jusicProperties.getMusicServeDomain() + "/login/cellphone"+params )
                        .asString();

                if (response.getStatus() != 200) {
                    failCount++;
                } else {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
//                    log.info("获取音乐结果：{}", jsonObject);
                    if (jsonObject.get("code").equals(200)) {
                        String cookie = jsonObject.getString("cookie");
                        NETEASE_COOKIE = cookie;
                        return cookie;
                    }else{
                        return jsonObject.getString("msg");
                    }
                }
            } catch (Exception e) {
                failCount++;
                log.error("网易音乐手機登錄异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
        }

        return "";
    }

    @Override
    public String netEaseLoginByEmail(String email, String pwd, String md5Pwd) {
        HttpResponse<String> response = null;
        Integer failCount = 0;

        while (failCount < jusicProperties.getRetryCount()) {
            try {
//                Unirest.setTimeouts(10000,15000);
                String params = "?email="+email;
                if(md5Pwd != null){
                    params += "&md5_password="+md5Pwd;
                }
                if(pwd != null){
                    params += "&password="+pwd;
                }
                params +="&realIP=120.32.197.228";
                response = Unirest.get(jusicProperties.getMusicServeDomain() + "/login"+params )
                        .asString();

                if (response.getStatus() != 200) {
                    failCount++;
                } else {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
//                    log.info("获取音乐结果：{}", jsonObject);
                    if (jsonObject.get("code").equals(200)) {
                        String cookie = jsonObject.getString("cookie");
                        if(!org.springframework.util.StringUtils.isEmpty(cookie)){
                            String tempCOOKIE = ReUtil.get("MUSIC_U=(.*?);", cookie.toString(), 0);
                            if(!org.springframework.util.StringUtils.isEmpty(tempCOOKIE)){
                                NETEASE_COOKIE = tempCOOKIE;
                            }
                            RetainKey retainKeyNew = new RetainKey();
                            retainKeyNew.setIsUsed(true);
                            retainKeyNew.setCreateTime(System.currentTimeMillis());
                            retainKeyNew.setKey(jusicProperties.getWyAccount());
                            retainKeyNew.setNeteaseCookie(cookie);
                            retainKeyRepository.addRetainKey(retainKeyNew);
                        }
                        return cookie;
                    }else{
                        return jsonObject.getString("msg");
                    }
                }
            } catch (Exception e) {
                failCount++;
                log.error("网易音乐郵箱登錄异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
        }

        return "";
    }

    @Override
    public void netEaseLoginRefresh() {
        HttpResponse<String> response = null;
        Integer failCount = 0;

            try {
//                Unirest.setTimeouts(10000,15000);

                response = Unirest.get(jusicProperties.getMusicServeDomain() + "/login/refresh" )
                        .asString();


            } catch (Exception e) {
                failCount++;
                log.error("网易音乐刷新异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }

    }

    @Override
    public void setNetEaseCookie(String cookie) {
        // 匹配到分号或串尾都算：手工填的 cookie 常常不带结尾分号
        String musicU = ReUtil.get("MUSIC_U=[^;]*", cookie, 0);
        if(!org.springframework.util.StringUtils.isEmpty(musicU)){
            NETEASE_COOKIE = musicU.endsWith(";") ? musicU : musicU + ";";
        }
        RetainKey retainKeyNew = new RetainKey();
        retainKeyNew.setIsUsed(true);
        retainKeyNew.setCreateTime(System.currentTimeMillis());
        retainKeyNew.setKey(jusicProperties.getWyAccount());
        retainKeyNew.setNeteaseCookie(cookie);
        retainKeyRepository.addRetainKey(retainKeyNew);
    }

    @Override
    public Long noDefaultPlaylistSize(String houseId) {
        return musicPickRepository.size(houseId);
    }

    /**
     * 获取点歌列表
     *
     * @return linked list
     */
    @Override
    public LinkedList<Music> getPickList(String houseId) {
        LinkedList<Music> result = new LinkedList<>();
        List<Music> pickMusicList = musicPickRepository.getPickMusicList(houseId);
        Music playing = musicPlayingRepository.getPlaying(houseId);
        try{
            Collections.reverse(pickMusicList);
            // 房间没有正在播放的歌曲时 getPlaying 返回 null。
            // 直接 add 会把 null 放进列表推给前端，前端 v-for 渲染 row.id 会抛 TypeError 导致整页白屏；
            // 而且下面的 forEach 会先在 null 上抛 NPE，导致后续歌曲的歌词都没被清空（推送体积暴涨）。
            if (playing != null) {
                result.add(playing);
            }
            result.addAll(pickMusicList);
            result.removeIf(Objects::isNull);

            result.forEach(m -> {
                // 由于歌词数据量太大了, 而且列表这种不需要关注歌词, 具体歌词放到推送音乐的时候再给提供
                m.setLyric("");
                m.setIps(null);
            });
        }catch(Exception e){
            log.error(e.getMessage());
        }
        return result;
    }

    @Override
    public Music getPlaying(String houseId) {
        Music playing = musicPlayingRepository.getPlaying(houseId);
        return playing;
    }

    @Override
    public LinkedList<Music> getSortedPickList(List<Music> musicList,String houseId) {
        LinkedList<Music> result = new LinkedList<>();
        List<Music> pickMusicList = musicList;//musicPickRepository.getPickMusicList();
        Collections.sort(pickMusicList,new MusicComparator());
        musicPickRepository.reset(houseId);
        musicPickRepository.rightPushAll(houseId,pickMusicList.toArray());
        Music playing = musicPlayingRepository.getPlaying(houseId);
        Collections.reverse(pickMusicList);
        // 同 getPickList：playing 可能为 null，不能直接入列表。
        // 注意本方法没有 try-catch，一旦 forEach 撞上 null 抛出的 NPE 会让整个请求失败。
        if (playing != null) {
            result.add(playing);
        }
        result.addAll(pickMusicList);
        result.removeIf(Objects::isNull);

        result.forEach(m -> {
            // 由于歌词数据量太大了, 而且列表这种不需要关注歌词, 具体歌词放到推送音乐的时候再给提供
            m.setLyric("");
            m.setIps(null);
        });
        return result;
    }

    public List<Music> getPickListNoPlaying(String houseId) {
        return musicPickRepository.getPickMusicList(houseId);
    }

    @Override
    public Long modifyPickOrder(LinkedList<Music> musicList,String houseId) {
        musicPickRepository.reset(houseId);
        return musicPickRepository.leftPushAll(houseId,musicList);
    }

    /**
     * 投票
     *
     * @return 失败 = 0, 成功 >= 1
     */
    @Override
    public Long vote(String sessionId,String houseId) {
        return musicVoteRepository.add(houseId,sessionId);
    }

    /**
     * 从 redis set 中获取参与投票的人数
     *
     * @return 参与投票人数
     */
    @Override
    public Long getVoteCount(String houseId) {
        return musicVoteRepository.size(houseId);
    }

    /**
     * 获取音乐
     * </p>
     * 外链, 歌词, 艺人, 专辑, 专辑图片, 时长
     *
     * @param keyword 音乐关键字 | 网易云音乐 id
     * @return 音乐信息
     */
    @Override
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
//                    log.info("获取音乐结果：{}, response: {}", jsonObject.get("message"), jsonObject);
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

    @Override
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
    @Override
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
//                    log.info("获取音乐结果：{}", jsonObject);
                    if (jsonObject.get("result").equals(100)) {
                        JSONArray data = jsonObject.getJSONObject("data").getJSONArray("list");
                        JSONObject singleObject = data.getJSONObject(0);
                        String songmid = singleObject.getString("songmid");
                        music = getQQMusicById(songmid,pick.getQuality());
                        return music;
//                        music = new Music();
//                        music.setSource("qq");
//                        String id = data.getString("songmid");
//                        music.setId(id);
//                        String lyrics = getQQLyrics(id);
//                        music.setLyric(lyrics);
//                        String name = data.getString("songname");
//                        music.setName(name);
//                        JSONArray singerArray = data.getJSONArray("singer");
//                        int singerSize = singerArray.size();
//                        String singerNames = "";
//                        for(int j = 0; j < singerSize; j++){
//                            singerNames += singerArray.getJSONObject(j).getString("name")+"&";
//                        }
//                        if(singerNames.endsWith("&")){
//                            singerNames = singerNames.substring(0,singerNames.length()-1);
//                        }
//                        music.setArtist(singerNames);
//                        long duration = data.getLong("interval")*1000;
//                        music.setDuration(duration);
//                        String url = data.getString("url");
//
//                        if(url == null){
//                            url = getQQMusicUrl(music.getId(),pick.g)
//                        }
//                        music.setUrl(url);
//
//                        Album album = new Album();
//                        Integer albumid = data.getInteger("albumid");
//                        album.setId(albumid);
//                        String albumname = data.getString("albumname");
//                        album.setName(albumname);
//                        album.setArtist(singerNames);
//                        String albummid = data.getString("albummid");
//                        album.setPictureUrl("https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
//                        music.setAlbum(album);
//                        music.setPictureUrl("https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
//                        return music;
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
        String cookie = NETEASE_COOKIE;
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = NETEASE_COOKIE;
                }
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/search").queryString("limit",10).queryString("offset",0).queryString("keywords",pick.getName()).queryString("cookie",cookie)
                        .asString();

                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
//                    log.info("获取音乐结果：{}", jsonObject);
                    if (jsonObject.get("code").equals(200)) {
                        JSONObject result = jsonObject.getJSONObject("result");
                        if(result.getInteger("songCount") > 0){
                            JSONObject data = this.matchOriginSong(result.getJSONArray("songs"), pick.getName());
                            String id = data.getString("id");
                            music = getWYMusicById(id,pick.getQuality());
//                            music.setId(id);
//                            String lyrics = getWYLyrics(id);
//                            music.setLyric(lyrics);
//                            String name = data.getString("name");
//                            music.setName(name);
//                            JSONArray singerArray = data.getJSONArray("artists");
//                            int singerSize = singerArray.size();
//                            String singerNames = "";
//                            for(int j = 0; j < singerSize; j++){
//                                singerNames += singerArray.getJSONObject(j).getString("name")+",";
//                            }
//                            if(singerNames.endsWith(",")){
//                                singerNames = singerNames.substring(0,singerNames.length()-1);
//                            }
//                            music.setArtist(singerNames);
//                            String url = getMusicUrl(id);
//                            music.setUrl(url);
//                            long duration = data.getLong("duration");
//                            music.setDuration(duration);
//                            Album album = new Album();
//                            JSONObject albumJSON = data.getJSONObject("album");
//                            Integer albumid = albumJSON.getInteger("id");
//                            album.setId(albumid);
//                            String albumname = albumJSON.getString("name");
//                            album.setName(albumname);
//                            album.setArtist(singerNames);
//                            album.setPictureUrl(albumJSON.getString("img1v1Url"));
//                            music.setAlbum(album);
//                            music.setPictureUrl(album.getPictureUrl());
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

    @Override
    public Music getAIMusic(String id) {
        Music music = null;
        String listStr = null;
        try {
            listStr = Unirest.get(jusicProperties.getAiUrl()).asString().getBody();//FileOperater.commonReadFile(resourceLoader.getResource(jusicProperties.getMusicJson()));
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

    private String getQQLyrics(String id){
        HttpResponse<String> response = null;
        Integer failCount = 0;

        while (failCount < jusicProperties.getRetryCount()) {
            try {
//                Unirest.setTimeouts(10000,15000);

                response = Unirest.get(jusicProperties.getMusicServeDomainQq() + "/lyric?songmid=" + id)
                        .asString();

                if (response.getStatus() != 200) {
                    failCount++;
                } else {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
//                    log.info("获取音乐结果：{}", jsonObject);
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
        String cookie = NETEASE_COOKIE;
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = NETEASE_COOKIE;
                }
//                Unirest.setTimeouts(10000,15000);
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/lyric").queryString("id",id).queryString("cookie",cookie)
                        .asString();

                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
//                    log.info("获取音乐结果：{}", jsonObject);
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

    @Override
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
//                    log.info("获取音乐结果：{}", jsonObject);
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
                            // QQ 取不到链接（一般是 cookie 没有会员态）时退到网易云同名版本。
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

    @Override
    public Music getWYMusicById(String id,String quality) {
        HttpResponse<String> response = null;
        Music music = null;

        Integer failCount = 0;
        String cookie = NETEASE_COOKIE;
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = NETEASE_COOKIE;
                }
//                response = Unirest.get(jusicProperties.getMusicServeDomain() + "/song/detail?ids=" + id)
//                        .asString();
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/song/detail").queryString("ids",id).queryString("cookie",cookie)
                        .asString();
                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
//                    log.info("获取音乐结果：{}", jsonObject);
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
        String cookie = NETEASE_COOKIE;
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = NETEASE_COOKIE;
                }
//                response = Unirest.get(jusicProperties.getMusicServeDomain() + "/song/detail?ids=" + id)
//                        .asString();
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/dj/program/detail").queryString("id",id).queryString("cookie",cookie)
                        .asString();
                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
//                    log.info("获取音乐结果：{}", jsonObject);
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
//                        if(url == null){
//                        }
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

    private JSONArray  getWYMusicsById(String ids) {
        HttpResponse<String> response = null;
        JSONArray buildJSONArray = new JSONArray();

        Integer failCount = 0;
        String cookie = NETEASE_COOKIE;
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = NETEASE_COOKIE;
                }
//                response = Unirest.get(jusicProperties.getMusicServeDomain() + "/song/detail?ids=" + ids)
//                        .asString();
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/song/detail").queryString("ids",ids).queryString("cookie",cookie)
                        .asString();
                if (response.getStatus() != 200) {
                    failCount++;
                } else {
                    JSONObject json = JSONObject.parseObject(response.getBody());
//                    log.info("获取音乐结果：{}", jsonObject);
                    if (json.get("code").equals(200)) {
                        buildJSONArray = new JSONArray();
                        JSONArray songs = json.getJSONArray("songs");
                        int size = songs.size();
                        for(int i = 0; i < size; i++){
                            JSONObject jsonObject = songs.getJSONObject(i);
                            JSONObject buildJSONObject = new JSONObject();
                            JSONObject albumJSON = jsonObject.getJSONObject("al");
                            JSONObject album = new JSONObject();
                            String albumid = albumJSON.getString("id");
                            String albumname = albumJSON.getString("name");
                            album.put("id",albumid);
                            album.put("name",albumname);
                            album.put("picture_url",albumJSON.getString("picUrl"));
                            JSONArray singerArray = jsonObject.getJSONArray("ar");
                            int singerSize = singerArray.size();
                            String singerNames = "";
                            for(int j = 0; j < singerSize; j++){
                                singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                            }
                            if(singerNames.endsWith("&")){
                                singerNames = singerNames.substring(0,singerNames.length()-1);
                            }
                            buildJSONObject.put("picture_url","");
                            buildJSONObject.put("artist",singerNames);
                            String songname = jsonObject.getString("name");
                            buildJSONObject.put("name",songname);
                            String songmid = jsonObject.getString("id");
                            buildJSONObject.put("id",songmid);
                            int interval = jsonObject.getInteger("dt");
                            buildJSONObject.put("duration",interval);
                            JSONObject privilege = new JSONObject();
                            int fee = jsonObject.getInteger("fee");
//                    if(fee == 0){
//                        privilege.put("st",0);
//                        privilege.put("fl",0);
//                    }else{
                            privilege.put("st",1);
                            privilege.put("fl",1);
//                    }
                            buildJSONObject.put("privilege",privilege);

                            buildJSONObject.put("album",album);
                            buildJSONArray.add(buildJSONObject);
                        }
                        return buildJSONArray;
                    }else{
                        return buildJSONArray;
                    }
                }
            } catch (Exception e) {
                failCount++;
                log.error("音乐获取异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
        }

        return buildJSONArray;
    }

    @Override
    public String getMusicUrl(String musicId,String quality) {
        HttpResponse<String> response = null;
        String result = null;
        int br = 999000;
        if("320000".equals(quality) || "320k".equals(quality)  || quality == null){
            br = 320000;
        }
        Integer failCount = 0;
        String cookie = NETEASE_COOKIE;
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = NETEASE_COOKIE;
                }
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/song/url").queryString("br",br).queryString("id",musicId).queryString("cookie",cookie)
                        .asString();
//                response = Unirest.get(jusicProperties.getMusicServeDomain() + "/song/url?br=128000&id=" + musicId + cookie)
//                        .asString();

                if (response.getStatus() == 200) {
                    JSONObject jsonObject = JSONObject.parseObject(response.getBody());
//                    log.info("获取音乐链接结果：{}, response: {}", jsonObject.get("message"), jsonObject);
                    if (jsonObject.get("code").equals(200)) {
                        JSONObject data = jsonObject.getJSONArray("data").getJSONObject(0);
                        // 网易对无有效登录态的取链请求不报错，而是返回 30 秒试听片段，
                        // 这里主动检测并告警，避免"会员失效"被静默当成正常歌曲推给用户
                        if (data.get("freeTrialInfo") != null) {
                            this.warnNeteaseTrial(musicId);
                        }
                        result = data.getString("url");
//                        if(result.indexOf("/ymusic/") != -1){
//                            result = "https://music.163.com/song/media/outer/url?id="+musicId+".mp3";
//                        }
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
        // CAS 保证并发取歌时只有一个线程推送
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

    @Override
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

    @Override
    public boolean deletePickMusic(Music music,String houseId) {
        List<Music> pickMusicList = musicPickRepository.getPickMusicList(houseId);
        boolean isDeleted = false;
        for (int i = 0; i < pickMusicList.size(); i++) {
            if(music.getSessionId() != null){
                if (pickMusicList.get(i).getName().equals(music.getName()) && music.getSessionId().equals(pickMusicList.get(i).getSessionId())) {
                    pickMusicList.remove(pickMusicList.get(i));
                    isDeleted = true;
                    break;
                }
            }else{
                if (music.getId().equals(pickMusicList.get(i).getId()) || pickMusicList.get(i).getName().equals(music.getName())) {
                    pickMusicList.remove(pickMusicList.get(i));
                    isDeleted = true;
                    break;
                }
            }
        }
        if(isDeleted){
            musicPickRepository.reset(houseId);
            if(pickMusicList != null && pickMusicList.size() != 0){
                musicPickRepository.rightPushAll(houseId,pickMusicList.toArray());
            }
        }
       return  isDeleted;
    }

    @Override
    public void topPickMusic(Music music,String houseId) {
        List<Music> newPickMusicList = new LinkedList<>();
        List<Music> pickMusicList = musicPickRepository.getPickMusicList(houseId);
        for (int i = 0; i < pickMusicList.size(); i++) {
            if (music.getId().equals(pickMusicList.get(i).getId())) {
                Music music2 = pickMusicList.get(i);
                music2.setTopTime(System.currentTimeMillis());
                newPickMusicList.add(music2);
                pickMusicList.remove(pickMusicList.get(i));
                break;
            }
        }
        pickMusicList.addAll(newPickMusicList);
        musicPickRepository.reset(houseId);
        musicPickRepository.rightPushAll(houseId,pickMusicList.toArray());
    }

    @Override
    public Long black(String id,String houseId) {
        return musicBlackRepository.add(id,houseId);
    }

    @Override
    public Long unblack(String id,String houseId) {
        return musicBlackRepository.remove(id,houseId);
    }

    @Override
    public boolean isBlack(String id,String houseId) {
        return musicBlackRepository.isMember(id,houseId);
    }

    @Override
    public boolean isPicked(String id,String houseId) {
        List<Music> pickMusicList = musicPickRepository.getPickMusicList(houseId);
        for (Music music : pickMusicList) {
            if (music.getId().equals(id)) {
                return true;
            }
        }
        Music playing = musicPlayingRepository.getPlaying(houseId);
        if(playing == null){
            return false;
        }
        return playing.getId().equals(id);
    }

    public Object[] getMusicById(String id,String houseId) {
        List<Music> pickMusicList = musicPickRepository.getPickMusicList(houseId);
        for (Music music : pickMusicList) {
            if (music.getId().equals(id)) {
                return new Object[]{music,pickMusicList};
            }
        }
        return null;
    }

    @Override
    public HulkPage search(Music music, HulkPage hulkPage) {
        if(music.getSource().equals("qq")){
            if("*热歌榜".equals(music.getName())){
                return searchQQTop(hulkPage);
            }
            else if(StringUtils.isGDMusicId(music.getName())){
                return searchQQGD(music.getName().substring(1),hulkPage);
            }else{
                return searchQQ(music,hulkPage);
            }
        }else if(music.getSource().equals("ai")){
            return searchAI(music,hulkPage);
        }if(music.getSource().equals("wydt")){
            if(StringUtils.isDTMusicId(music.getName())){
                return searchWYDT(music.getName().substring(1),hulkPage);
            }else{
                return searchWYDT(music,hulkPage);
            }
        }else{
            if("*热歌榜".equals(music.getName())){
                return searchWYGD(jusicProperties.getWyTopUrl(),hulkPage);
            }else if(StringUtils.isGDMusicId(music.getName())){
                return searchWYGD(music.getName().substring(1),hulkPage);
            }else{
                return searchWY(music,hulkPage);
            }
        }
//        StringBuilder url = new StringBuilder()
//                .append(jusicProperties.getMusicServeDomain())
//                .append("/netease/songs/")
//                .append(music.getName())
//                .append("/search")
//                .append("/").append(hulkPage.getPageIndex() - 1)
//                .append("/").append(hulkPage.getPageSize());
//        HttpResponse<String> response = null;
//        try {
//            response = Unirest.get(url.toString())
//                    .asString();
//            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
//            if (responseJsonObject.getInteger("code") == 1) {
//                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("data");
//                Integer count = responseJsonObject.getJSONObject("data").getInteger("count");
//                List list = JSONObject.parseObject(JSONObject.toJSONString(data), List.class);
//                hulkPage.setData(list);
//                hulkPage.setTotalSize(count);
//            } else {
//                log.info("音乐搜索接口异常, 请检查音乐服务");
//            }
//        } catch (Exception e) {
//            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
//        }
//        return hulkPage;
    }

    private HulkPage searchQQ(Music music,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/search?key=")
                .append(StringUtils.encodeString(music.getName()))
                .append("&pageNo=").append(hulkPage.getPageIndex())
                .append("&pageSize=").append(hulkPage.getPageSize());
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString()).asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("list");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++){
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    String albummid = jsonObject.getString("albummid");
                    buildJSONObject.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    JSONArray singerArray = jsonObject.getJSONArray("singer");
                    int singerSize = singerArray.size();
                    String singerNames = "";
                    for(int j = 0; j < singerSize; j++){
                        singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                    }
                    if(singerNames.endsWith("&")){
                        singerNames = singerNames.substring(0,singerNames.length()-1);
                    }
                    buildJSONObject.put("artist",singerNames);
                    String songname = jsonObject.getString("songname");
                    buildJSONObject.put("name",songname);
                    String songmid = jsonObject.getString("songmid");
                    buildJSONObject.put("id",songmid);
                    int interval = jsonObject.getInteger("interval");
                    buildJSONObject.put("duration",interval*1000);
                    JSONObject privilege = new JSONObject();
                    privilege.put("st",1);
                    privilege.put("fl",1);
                    buildJSONObject.put("privilege",privilege);

                    JSONObject album = new JSONObject();
                    album.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    String albumid = jsonObject.getString("albumid");
                    String albumname = jsonObject.getString("albumname");
                    album.put("id",albumid);
                    album.put("name",albumname);
                    buildJSONObject.put("album",album);
                    buildJSONArray.add(buildJSONObject);
                }
                Integer count = responseJsonObject.getJSONObject("data").getInteger("total");
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    private HulkPage searchQQGD(String id,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/songlist?id=")
                .append(id);
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString())
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("songlist");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                int offset = (hulkPage.getPageIndex()-1)*hulkPage.getPageSize();
                int pages = (size+hulkPage.getPageSize()-1)/hulkPage.getPageSize();
                if(hulkPage.getPageIndex() > pages){
                    List list = JSONObject.parseObject(JSONObject.toJSONString(new JSONArray()), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(size);
                    return  hulkPage;
                }
                for(int i = offset; i < (hulkPage.getPageIndex()==pages?size:hulkPage.getPageIndex()*hulkPage.getPageSize()); i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    String albummid = jsonObject.getString("albummid");
                    buildJSONObject.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    JSONArray singerArray = jsonObject.getJSONArray("singer");
                    int singerSize = singerArray.size();
                    String singerNames = "";
                    for(int j = 0; j < singerSize; j++){
                        singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                    }
                    if(singerNames.endsWith("&")){
                        singerNames = singerNames.substring(0,singerNames.length()-1);
                    }
                    buildJSONObject.put("artist",singerNames);
                    String songname = jsonObject.getString("songname");
                    buildJSONObject.put("name",songname);
                    String songmid = jsonObject.getString("songmid");
                    buildJSONObject.put("id",songmid);
                    int interval = jsonObject.getInteger("interval");
                    buildJSONObject.put("duration",interval*1000);
                    JSONObject privilege = new JSONObject();
                    privilege.put("st",1);
                    privilege.put("fl",1);
                    buildJSONObject.put("privilege",privilege);

                    JSONObject album = new JSONObject();
                    album.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    String albumid = jsonObject.getString("albumid");
                    String albumname = jsonObject.getString("albumname");
                    album.put("id",albumid);
                    album.put("name",albumname);
                    buildJSONObject.put("album",album);
                    buildJSONArray.add(buildJSONObject);
                }
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(size);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    private HulkPage searchQQTop(HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/top?id=26")
                .append("&pageNo=").append(hulkPage.getPageIndex())
                .append("&pageSize=").append(hulkPage.getPageSize());
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString())
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                responseJsonObject = responseJsonObject.getJSONObject("data");
                JSONArray data = responseJsonObject.getJSONArray("list");
                Integer count = responseJsonObject.getInteger("total");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    String albummid = jsonObject.getString("albumMid");
                    buildJSONObject.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    JSONArray singerArray = jsonObject.getJSONArray("singer");
                    int singerSize = singerArray.size();
                    String singerNames = "";
                    for(int j = 0; j < singerSize; j++){
                        singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                    }
                    if(singerNames.endsWith("&")){
                        singerNames = singerNames.substring(0,singerNames.length()-1);
                    }
                    buildJSONObject.put("artist",singerNames);
                    String songname = jsonObject.getString("name");
                    buildJSONObject.put("name",songname);
                    String songmid = jsonObject.getString("mid");
                    buildJSONObject.put("id",songmid);
                    int interval = jsonObject.getInteger("interval");
                    buildJSONObject.put("duration",interval*1000);
                    JSONObject privilege = new JSONObject();
                    privilege.put("st",1);
                    privilege.put("fl",1);
                    buildJSONObject.put("privilege",privilege);

                    JSONObject album = new JSONObject();
                    album.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    JSONObject albumObject = jsonObject.getJSONObject("album");
                    String albumid = albumObject.getString("mid");
                    String albumname = albumObject.getString("name");
                    album.put("id",albumid);
                    album.put("name",albumname);
                    buildJSONObject.put("album",album);
                    buildJSONArray.add(buildJSONObject);
                }
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    private String[] searchQQGD(String id) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/songlist?id=")
                .append(id);
        HttpResponse<String> response = null;
        ArrayList<String> ids = new ArrayList<>();
        try {
            response = Unirest.get(url.toString())
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("songlist");
                int size = data.size();
                if(size != 0) {
                    for (int i = 0; i < size; i++) {
                        JSONObject jsonObject = data.getJSONObject(i);
                        String songmid = jsonObject.getString("songmid")+"___qq";
                        ids.add(songmid);
                    }
                }else{
                    return new String[]{};
                }
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            return null;
        }
        String[] idsStr = new String[ids.size()];
        ids.toArray(idsStr);
        return idsStr;
    }

    private HulkPage searchWY(Music music,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/search");
        HttpResponse<String> response = null;
        String cookie = NETEASE_COOKIE;
        Integer failCount = 0;
        while (failCount < 2) {
            try {
                if(failCount.equals(0)){
                    cookie = "";
                }else{
                    cookie = NETEASE_COOKIE;
                }
//                HttpClient httpClient = HttpClients.custom()
//                        .setDefaultRequestConfig(RequestConfig.custom()
//                                .setCookieSpec(CookieSpecs.STANDARD).build())
//                        .build();
//                Unirest.setHttpClient(httpClient);
                response = Unirest.post(url.toString()).queryString("keywords",music.getName()).queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",cookie)
                        .asString();
                JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
                if (responseJsonObject.getInteger("code") == 200) {
                    JSONArray data = responseJsonObject.getJSONObject("result").getJSONArray("songs");
                    int size = data.size();
                    JSONArray buildJSONArray = new JSONArray();
                    for(int i = 0; i < size; i++){
                        JSONObject jsonObject = data.getJSONObject(i);
                        JSONObject buildJSONObject = new JSONObject();
                        JSONObject albumObject = jsonObject.getJSONObject("album");
                        JSONArray singerArray = jsonObject.getJSONArray("artists");
                        int singerSize = singerArray.size();
                        String singerNames = "";
                        for(int j = 0; j < singerSize; j++){
                            singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                        }
                        if(singerNames.endsWith("&")){
                            singerNames = singerNames.substring(0,singerNames.length()-1);
                        }
                        buildJSONObject.put("picture_url","");
                        buildJSONObject.put("artist",singerNames);
                        String songname = jsonObject.getString("name");
                        buildJSONObject.put("name",songname);
                        String songmid = jsonObject.getString("id");
                        buildJSONObject.put("id",songmid);
                        int interval = jsonObject.getInteger("duration");
                        buildJSONObject.put("duration",interval);
                        JSONObject privilege = new JSONObject();
                        int fee = jsonObject.getInteger("fee");
//                    if(fee == 0){
//                        privilege.put("st",0);
//                        privilege.put("fl",0);
//                    }else{
                        privilege.put("st",1);
                        privilege.put("fl",1);
//                    }
                        buildJSONObject.put("privilege",privilege);

                        JSONObject album = new JSONObject();
                        album.put("picture_url","");
                        String albumid = albumObject.getString("id");
                        String albumname = albumObject.getString("name");
                        album.put("id",albumid);
                        album.put("name",albumname);
                        buildJSONObject.put("album",album);
                        buildJSONArray.add(buildJSONObject);
                    }
                    Integer count = responseJsonObject.getJSONObject("result").getInteger("songCount");
                    List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(count);
                    return hulkPage;
                } else {
                    log.info("音乐搜索接口异常, 请检查音乐服务");
                    failCount++;
//                return null;
                }
            } catch (Exception e) {
                log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
                failCount++;
            }
        }

        return hulkPage;
    }

    private HulkPage searchWYDT(Music music,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/search");
        HttpResponse<String> response = null;
        String cookie = NETEASE_COOKIE;
        Integer failCount = 0;
        while (failCount < 2) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = NETEASE_COOKIE;
                }
//                HttpClient httpClient = HttpClients.custom()
//                        .setDefaultRequestConfig(RequestConfig.custom()
//                                .setCookieSpec(CookieSpecs.STANDARD).build())
//                        .build();
//                Unirest.setHttpClient(httpClient);
                response = Unirest.post(url.toString()).queryString("keywords",music.getName()).queryString("type",2000).queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",cookie)
                        .asString();
                JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
                if (responseJsonObject.getInteger("code") == 200) {
                    JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("resources");
                    int size = data.size();
                    JSONArray buildJSONArray = new JSONArray();
                    for(int i = 0; i < size; i++){
                        JSONObject jsonObject = data.getJSONObject(i);
                        JSONObject buildJSONObject = new JSONObject();
                        JSONObject baseInfoObject = jsonObject.getJSONObject("baseInfo");
                        JSONObject albumObject = baseInfoObject.getJSONObject("mainSong").getJSONObject("album");
                        JSONObject djObject = baseInfoObject.getJSONObject("dj");
                        String singerNames = djObject.getString("nickname");
                        buildJSONObject.put("picture_url",baseInfoObject.getString("coverUrl"));
                        buildJSONObject.put("artist",singerNames);
                        String songname = baseInfoObject.getString("name");
                        buildJSONObject.put("name",songname);
                        String songmid = jsonObject.getString("resourceId");
                        buildJSONObject.put("id",songmid);
                        int interval = baseInfoObject.getJSONObject("mainSong").getInteger("duration");
                        buildJSONObject.put("duration",interval);
                        JSONObject privilege = new JSONObject();
                        privilege.put("st",1);
                        privilege.put("fl",1);
                        buildJSONObject.put("privilege",privilege);

                        JSONObject album = new JSONObject();
                        album.put("picture_url","");
                        String albumid = albumObject.getString("id");
                        String albumname = jsonObject.getString("name");
                        album.put("id",albumid);
                        album.put("name",albumname);
                        buildJSONObject.put("album",album);
                        buildJSONArray.add(buildJSONObject);
                    }
                    Integer count = responseJsonObject.getJSONObject("data").getInteger("totalCount");
                    List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(count);
                    return hulkPage;
                } else {
                    log.info("音乐搜索接口异常, 请检查音乐服务");
                    failCount++;
//                return null;
                }
            } catch (Exception e) {
                log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
                failCount++;
            }
        }

        return hulkPage;
    }

    /**
     * 网易歌单
     * @param id
     * @param hulkPage
     * @return
     */
    private HulkPage searchWYGD(String id,HulkPage hulkPage) {
//        StringBuilder url = new StringBuilder()
//                .append(jusicProperties.getMusicServeDomain())
//                .append("/playlist/detail?id=")
//                .append(id)
//                .append("&cookie="+NETEASE_COOKIE);
        HttpResponse<String> response = null;
        try {

            response = Unirest.post(jusicProperties.getMusicServeDomain() + "/playlist/detail").queryString("id",id).queryString("cookie",NETEASE_COOKIE)
                    .asString();
//            response = Unirest.get(url.toString())
//                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONObject("playlist").getJSONArray("trackIds");
                int size = data.size();
                int offset = (hulkPage.getPageIndex()-1)*hulkPage.getPageSize();
                int pages = (size+hulkPage.getPageSize()-1)/hulkPage.getPageSize();
                if(hulkPage.getPageIndex() > pages){
                    List list = JSONObject.parseObject(JSONObject.toJSONString(new JSONArray()), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(size);
                    return  hulkPage;
                }
                Set<String> ids = new LinkedHashSet<>();
                for(int i = offset; i < (hulkPage.getPageIndex()==pages?size:hulkPage.getPageIndex()*hulkPage.getPageSize()); i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    ids.add(jsonObject.getString("id"));
                }
                if(ids.size() > 0){
                    String idsStr = String.join(",",ids);
                    List list = JSONObject.parseObject(JSONObject.toJSONString( getWYMusicsById(idsStr)), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(size);
                }
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    /**
     * 网易电台
     * @param id
     * @param hulkPage
     * @return
     */
    private HulkPage searchWYDT(String id,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/dj/program");
//                .append(songList.getName());
        HttpResponse<String> response = null;
        try {
            response = Unirest.post(url.toString()).queryString("rid",id).queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",NETEASE_COOKIE)
                    .asString();

//            response = Unirest.get(url.toString())
//                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONArray("programs");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++){
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    JSONObject albumObject = jsonObject.getJSONObject("mainSong").getJSONObject("album");
                    JSONObject djObject = jsonObject.getJSONObject("dj");
                    String singerNames = djObject.getString("nickname");
                    buildJSONObject.put("picture_url",jsonObject.getString("coverUrl"));
                    buildJSONObject.put("artist",singerNames);
                    String songname = jsonObject.getString("name");
                    buildJSONObject.put("name",songname);
                    String songmid = jsonObject.getString("id");
                    buildJSONObject.put("id",songmid);
                    int interval = jsonObject.getInteger("duration");
                    buildJSONObject.put("duration",interval);
                    JSONObject privilege = new JSONObject();
                    privilege.put("st",1);
                    privilege.put("fl",1);
                    buildJSONObject.put("privilege",privilege);

                    JSONObject album = new JSONObject();
                    album.put("picture_url","");
                    String albumid = albumObject.getString("id");
                    String albumname = jsonObject.getString("name");
                    album.put("id",albumid);
                    album.put("name",albumname);
                    buildJSONObject.put("album",album);
                    buildJSONArray.add(buildJSONObject);
                }
                Integer count = responseJsonObject.getInteger("count");
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("电台节目搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("电台节目搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    private String[] searchWYGD(String id) {
        HttpResponse<String> response = null;
        ArrayList<String> ids = new ArrayList();
        try {
            response = Unirest.post(jusicProperties.getMusicServeDomain() + "/playlist/detail").queryString("id",id).queryString("cookie",NETEASE_COOKIE)
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONObject("playlist").getJSONArray("trackIds");
                if(data == null){
                    return new String[]{};
                }
                int size = data.size();

                for(int i = 0; i < size; i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    ids.add(jsonObject.getString("id"));
                }
            } else {
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            return null;
        }
        String[] idsStr = new String[ids.size()];
        ids.toArray(idsStr);
        return idsStr;
    }

    /**

     *     * 网易歌单搜索 @param songList
     * @param hulkPage
     * @return
     */
    private HulkPage searchWYGD(SongList songList, HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/search");
        HttpResponse<String> response = null;
        String cookie = NETEASE_COOKIE;
        Integer failCount = 0;
        while (failCount < 2) {
            if(failCount.equals(1)){
                cookie = NETEASE_COOKIE;
            }else{
                cookie = "";
            }
            try {
                response = Unirest.post(url.toString()).queryString("type",1000).queryString("keywords",songList.getName()).queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",cookie)
                        .asString();
                JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
                if (responseJsonObject.getInteger("code") == 200) {
                    JSONArray data = responseJsonObject.getJSONObject("result").getJSONArray("playlists");
                    int size = data.size();
                    JSONArray buildJSONArray = new JSONArray();
                    for(int i = 0; i < size; i++){
                        JSONObject jsonObject = data.getJSONObject(i);
                        JSONObject buildJSONObject = new JSONObject();
                        buildJSONObject.put("name",jsonObject.getString("name"));
                        buildJSONObject.put("desc",jsonObject.getString("description"));
                        buildJSONObject.put("id",jsonObject.getString("id"));
                        buildJSONObject.put("pictureUrl",jsonObject.getString("coverImgUrl"));
                        buildJSONObject.put("playCount",jsonObject.getInteger("playCount"));
                        buildJSONObject.put("bookCount",jsonObject.getInteger("bookCount"));
                        JSONObject creator = jsonObject.getJSONObject("creator");
                        buildJSONObject.put("creator",creator.getString("nickname"));
                        buildJSONObject.put("creatorUid",creator.getString("userId"));
                        buildJSONObject.put("songCount",jsonObject.getInteger("trackCount"));
                        buildJSONArray.add(buildJSONObject);
                    }
                    Integer count = responseJsonObject.getJSONObject("result").getInteger("playlistCount");
                    List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(count);
                    return hulkPage;
                } else {
                    log.info("音乐搜索接口异常, 请检查音乐服务");
                    failCount++;
                }
            } catch (Exception e) {
                failCount++;
                log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
        }

        return hulkPage;
    }

    private HulkPage searchWYGDAll(HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/top/playlist");
        HttpResponse<String> response = null;
        try {
            response = Unirest.post(url.toString()).queryString("order","hot").queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",NETEASE_COOKIE)
                    .asString();

//            response = Unirest.get(url.toString())
//                    .asString();

            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONArray("playlists");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++){
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("name"));
                    buildJSONObject.put("desc",jsonObject.getString("description"));
                    buildJSONObject.put("id",jsonObject.getString("id"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("coverImgUrl"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("playCount"));
                    buildJSONObject.put("bookCount",jsonObject.getInteger("subscribedCount"));
                    JSONObject creator = jsonObject.getJSONObject("creator");
                    buildJSONObject.put("creator",creator.getString("nickname"));
                    buildJSONObject.put("creatorUid",creator.getString("userId"));
                    buildJSONObject.put("songCount",jsonObject.getInteger("trackCount"));
                    buildJSONArray.add(buildJSONObject);
                }
                Integer count = responseJsonObject.getInteger("total");
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    private HulkPage searchWYGDByUid(SongList songList,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/user/playlist");
//                .append(songList.getName());
        HttpResponse<String> response = null;
        try {
            response = Unirest.post(url.toString()).queryString("uid",songList.getName()).queryString("cookie",NETEASE_COOKIE)
                    .asString();

//            response = Unirest.get(url.toString())
//                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONArray("playlist");
                int size = data.size();
                int offset = (hulkPage.getPageIndex()-1)*hulkPage.getPageSize();
                int pages = (size+hulkPage.getPageSize()-1)/hulkPage.getPageSize();
                if(hulkPage.getPageIndex() > pages){
                    List list = JSONObject.parseObject(JSONObject.toJSONString(new JSONArray()), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(size);
                    return  hulkPage;
                }
                JSONArray buildJSONArray = new JSONArray();
                for(int i = offset; i < (hulkPage.getPageIndex()==pages?size:hulkPage.getPageIndex()*hulkPage.getPageSize()); i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("name"));
                    buildJSONObject.put("desc",jsonObject.getString("description"));
                    buildJSONObject.put("id",jsonObject.getString("id"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("coverImgUrl"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("playCount"));
                    buildJSONObject.put("bookCount",jsonObject.getInteger("subscribedCount"));
                    JSONObject creator = jsonObject.getJSONObject("creator");
                    buildJSONObject.put("creator",creator.getString("nickname"));
                    buildJSONObject.put("creatorUid",creator.getString("userId"));
                    buildJSONObject.put("songCount",jsonObject.getInteger("trackCount"));
                    buildJSONArray.add(buildJSONObject);

                }
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(size);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    private HulkPage searchWYDTByUid(SongList songList,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/user/audio");
//                .append(songList.getName());
        HttpResponse<String> response = null;
        try {
            response = Unirest.post(url.toString()).queryString("uid",songList.getName()).queryString("cookie",NETEASE_COOKIE)
                    .asString();

//            response = Unirest.get(url.toString())
//                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONArray("djRadios");
                int size = data.size();
                int offset = (hulkPage.getPageIndex()-1)*hulkPage.getPageSize();
                int pages = (size+hulkPage.getPageSize()-1)/hulkPage.getPageSize();
                if(hulkPage.getPageIndex() > pages){
                    List list = JSONObject.parseObject(JSONObject.toJSONString(new JSONArray()), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(size);
                    return  hulkPage;
                }
                JSONArray buildJSONArray = new JSONArray();
                for(int i = offset; i < (hulkPage.getPageIndex()==pages?size:hulkPage.getPageIndex()*hulkPage.getPageSize()); i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("name"));
                    buildJSONObject.put("desc",jsonObject.getString("description"));
                    buildJSONObject.put("id",jsonObject.getString("id"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("picUrl"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("playCount"));
                    buildJSONObject.put("bookCount",jsonObject.getInteger("subCount"));
                    JSONObject creator = jsonObject.getJSONObject("dj");
                    buildJSONObject.put("creator",creator.getString("nickname"));
                    buildJSONObject.put("creatorUid",creator.getString("userId"));
                    buildJSONObject.put("songCount",jsonObject.getInteger("programCount"));
                    buildJSONArray.add(buildJSONObject);

                }
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(size);
            } else {
                log.info("电台搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("电台搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    /**
     * QQ歌单搜索
     * @param songList
     * @param hulkPage
     * @return
     */
    private HulkPage searchQQGD(SongList songList, HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/search?t=2&key=")
                .append(StringUtils.encodeString(songList.getName()))
                .append("&pageNo=").append(hulkPage.getPageIndex())
                .append("&pageSize=").append(hulkPage.getPageSize());
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString()).asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("list");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++){
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("dissname"));
                    buildJSONObject.put("desc",jsonObject.getString("introduction"));
                    buildJSONObject.put("id",jsonObject.getString("dissid"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("imgurl"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("listennum"));
                    buildJSONObject.put("bookCount",null);
                    JSONObject creator = jsonObject.getJSONObject("creator");
                    buildJSONObject.put("creator",creator.getString("name"));
                    buildJSONObject.put("creatorUid",creator.getString("qq"));
                    buildJSONObject.put("songCount",jsonObject.getInteger("song_count"));
                    buildJSONArray.add(buildJSONObject);
                }
                Integer count = responseJsonObject.getJSONObject("data").getInteger("total");
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    private HulkPage searchQQGDAll(HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/songlist/list?category=10000000")
                .append("&pageNo=").append(hulkPage.getPageIndex())
                .append("&pageSize=").append(hulkPage.getPageSize());
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString())
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("list");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++){
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("dissname"));
                    buildJSONObject.put("desc",jsonObject.getString("introduction"));
                    buildJSONObject.put("id",jsonObject.getString("dissid"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("imgurl"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("listennum"));
                    buildJSONObject.put("bookCount",null);
                    JSONObject creator = jsonObject.getJSONObject("creator");
                    buildJSONObject.put("creator",creator.getString("name"));
                    buildJSONObject.put("creatorUid",creator.getString("qq"));
                    buildJSONObject.put("songCount",null);
                    buildJSONArray.add(buildJSONObject);
                }
                Integer count = responseJsonObject.getJSONObject("data").getInteger("total");
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    private HulkPage searchQQGDByUid(SongList songList,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/user/songlist?id=")
                .append(songList.getName());
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString())
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("list");
                int size = data.size();
                int offset = (hulkPage.getPageIndex()-1)*hulkPage.getPageSize();
                int pages = (size+hulkPage.getPageSize()-1)/hulkPage.getPageSize();
                if(hulkPage.getPageIndex() > pages){
                    List list = JSONObject.parseObject(JSONObject.toJSONString(new JSONArray()), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(size);
                    return  hulkPage;
                }
                JSONArray buildJSONArray = new JSONArray();
                JSONObject creatorJson = responseJsonObject.getJSONObject("data").getJSONObject("creator");
                String creator = creatorJson.getString("hostname");
                String creatorUid = creatorJson.getString("hostuin");

                for(int i = offset; i < (hulkPage.getPageIndex()==pages?size:hulkPage.getPageIndex()*hulkPage.getPageSize()); i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("diss_name"));
                    buildJSONObject.put("desc","");
                    buildJSONObject.put("id",jsonObject.getString("tid"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("diss_cover"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("listen_num"));
                    buildJSONObject.put("bookCount",null);
                    buildJSONObject.put("creator",creator);
                    buildJSONObject.put("creatorUid",creatorUid);
                    buildJSONObject.put("songCount",jsonObject.getInteger("song_cnt"));
                    buildJSONArray.add(buildJSONObject);

                }
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(size);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    private JSONArray getCurrentPageList(int pageNo,int pageSize,JSONArray data){
        int size = data.size();
        int pages = (size+pageSize-1)/pageSize;
        if(pageNo > pages){
            return new JSONArray();
        }else{
            JSONArray pagedArray = new JSONArray();
            for(int i = (pageNo-1)*pageSize; i < (pageNo==pages?size:pageNo*pageSize); i++) {
                pagedArray.add(data.getJSONObject(i));
            }
            return pagedArray;
        }
    }

    private JSONArray getAICurrentPageList(int pageNo,int pageSize,JSONArray data){
        int size = data.size();
        int pages = (size+pageSize-1)/pageSize;
        if(pageNo > pages){
            return new JSONArray();
        }else{
            JSONArray pagedArray = new JSONArray();
            for(int i = (pageNo-1)*pageSize; i < (pageNo==pages?size:pageNo*pageSize); i++) {
                JSONObject jsonObject = data.getJSONObject(i).getJSONObject("clip");
                JSONObject buildJSONObject = new JSONObject();
                buildJSONObject.put("artist",jsonObject.getString("display_name"));
                String songname = jsonObject.getString("title");
                buildJSONObject.put("name",songname);
                String songmid = jsonObject.getString("id");
                buildJSONObject.put("id",songmid);
                JSONObject metaData = jsonObject.getJSONObject("metadata");
                Double durationDouble = metaData.getDouble("duration");
                durationDouble = durationDouble*1000;
                long interval = durationDouble.longValue();
                buildJSONObject.put("duration",interval);
                JSONObject privilege = new JSONObject();
                privilege.put("st",1);
                privilege.put("fl",1);
                buildJSONObject.put("privilege",privilege);

                JSONObject album = new JSONObject();
                String picUrl = jsonObject.getString("image_url");
                buildJSONObject.put("picture_url",picUrl);
                album.put("picture_url",picUrl);
                album.put("id",songmid);
                album.put("name",songname);
                buildJSONObject.put("album",album);
                pagedArray.add(buildJSONObject);
            }
            return pagedArray;
        }
    }

    private JSONArray getAICurrentPageListDirect(int pageNo,int pageSize,JSONArray data){
        int size = data.size();
        int pages = (size+pageSize-1)/pageSize;
        if(pageNo > pages){
            return new JSONArray();
        }else{
            JSONArray pagedArray = new JSONArray();
            for(int i = (pageNo-1)*pageSize; i < (pageNo==pages?size:pageNo*pageSize); i++) {

                pagedArray.add(data.getJSONObject(i));
            }
            return pagedArray;
        }
    }
    private HulkPage searchAI(Music music,HulkPage hulkPage) {
        String listStr = null;
        try {
            listStr = Unirest.get(jusicProperties.getAiUrl()).asString().getBody();//FileOperater.commonReadFile(resourceLoader.getResource(jusicProperties.getMusicJson()));
        } catch (Exception e) {
            log.error("访问ai播放列表失败，message:[{}]",e.getMessage());
        }
        if(listStr == null || "".equals(listStr)) {
            hulkPage.setTotalSize(0);
            hulkPage.setData(new Object[]{});
            return hulkPage;
        }
        JSONObject result = JSONObject.parseObject(listStr);
        Integer virTotal = result.getInteger("num_total_results");
        if(virTotal == null || virTotal < 1){
            hulkPage.setTotalSize(0);
            hulkPage.setData(new Object[]{});
            return hulkPage;
        }
        JSONArray musicList = result.getJSONArray("playlists");
        JSONArray data = musicList.stream()
                .flatMap(obj -> ((JSONObject) obj).getJSONArray("playlist_clips").stream())
                .collect(Collectors.toCollection(JSONArray::new));

        int size = data.size();
        if(music.getName() == null || "".equals(music.getName())) {
            List list = JSONObject.parseObject(JSONObject.toJSONString(getAICurrentPageList(hulkPage.getPageIndex(),hulkPage.getPageSize(),data)), List.class);
            hulkPage.setData(list);
            hulkPage.setTotalSize(size);
            return hulkPage;
        }
        JSONArray buildJSONArray = new JSONArray();

        for(int i = 0; i < size; i++) {
            JSONObject jsonObject = data.getJSONObject(i).getJSONObject("clip");
            if (jsonObject.getString("display_name").indexOf(music.getName()) != -1 || jsonObject.getString("title").indexOf(music.getName()) != -1) {
                JSONObject buildJSONObject = new JSONObject();
                buildJSONObject.put("artist",jsonObject.getString("display_name"));
                String songname = jsonObject.getString("title");
                buildJSONObject.put("name",songname);
                String songmid = jsonObject.getString("id");
                buildJSONObject.put("id",songmid);
                JSONObject metaData = jsonObject.getJSONObject("metadata");
                Double durationDouble = metaData.getDouble("duration");
                durationDouble = durationDouble*1000;
                long interval = durationDouble.longValue();
                buildJSONObject.put("duration",interval);
                JSONObject privilege = new JSONObject();
                privilege.put("st",1);
                privilege.put("fl",1);
                buildJSONObject.put("privilege",privilege);

                JSONObject album = new JSONObject();
                String picUrl = jsonObject.getString("image_url");
                buildJSONObject.put("picture_url",picUrl);
                album.put("picture_url",picUrl);
                album.put("id",songmid);
                album.put("name",songname);
                buildJSONObject.put("album",album);
                buildJSONArray.add(buildJSONObject);
            }
        }
        if(buildJSONArray.size() > 0){
            List list = JSONObject.parseObject(JSONObject.toJSONString(getAICurrentPageListDirect(hulkPage.getPageIndex(),hulkPage.getPageSize(),buildJSONArray)), List.class);
            hulkPage.setTotalSize(buildJSONArray.size());
            hulkPage.setData(list);
        }else{
            hulkPage.setTotalSize(0);
            hulkPage.setData(new Object[]{});
            return hulkPage;
        }
        return hulkPage;
    }

     /*     * 网易用户搜索 @param musicUser
     * @param hulkPage
     * @return
             */
    private HulkPage searchWYGD(MusicUser musicUser, HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/search");
        HttpResponse<String> response = null;
        Integer failCount = 0;
        String cookie = NETEASE_COOKIE;
        while (failCount < 2) {
            try {
                if(failCount.equals(0)){
                    cookie = "";
                }else{
                    cookie = NETEASE_COOKIE;
                }
//
            response = Unirest.post(url.toString()).queryString("type",1002).queryString("keywords",musicUser.getNickname()).queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",cookie)
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONObject("result").getJSONArray("userprofiles");
                Integer count = responseJsonObject.getJSONObject("result").getInteger("userprofileCount");
                List list = JSONObject.parseObject(JSONObject.toJSONString(data), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
                return hulkPage;
            } else {
                failCount++;
                log.info("网易用户搜索接口异常, 请检查音乐服务");
//                return null;
            }
        } catch (Exception e) {
                failCount++;
            log.error("网易用户搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }}
        return hulkPage;
    }


    @Override
    public boolean clearPlayList(String houseId) {
        musicPickRepository.reset(houseId);
        return true;
    }

    @Override
    public String showBlackMusic(String houseId) {
        Set blackList = musicBlackRepository.showBlackList(houseId);
        if(blackList != null && blackList.size() > 0){
           return String.join(",",blackList);
        }
        return  null;
    }

    @Override
    public Page<List<SongList>> search(SongList songList, HulkPage hulkPage) {
        if("qq".equals(songList.getSource())){
            if(songList.getName() == null || songList.getName() == ""){
                return this.searchQQGDAll(hulkPage);
            }else{
                return this.searchQQGD(songList,hulkPage);
            }
        }else if("qq_user".equals(songList.getSource())){
            if(songList.getName() != null && StringUtils.isUserId(songList.getName()) ){
                return this.searchQQGDByUid(songList,hulkPage);
            }else{
                return hulkPage;
            }
        }else if("wy_user".equals(songList.getSource())){
            if(songList.getName() != null && StringUtils.isUserId(songList.getName()) ){
                return this.searchWYGDByUid(songList,hulkPage);
            }else{
                return hulkPage;
            }
        }else if("wy_userdj".equals(songList.getSource())){
            if(songList.getName() != null && StringUtils.isUserId(songList.getName()) ){
                return this.searchWYDTByUid(songList,hulkPage);
            }else{
                return hulkPage;
            }
        }else{
            if(songList.getName() == null || songList.getName() == ""){
                return this.searchWYGDAll(hulkPage);
            }else{
                return this.searchWYGD(songList,hulkPage);
            }
        }
    }

    @Override
    public Page<List<MusicUser>> search(MusicUser musicUser, HulkPage hulkPage) {
        if("qq".equals(musicUser.getSource())){
            return this.searchWYGD(musicUser,hulkPage);
        }else{
            return this.searchWYGD(musicUser,hulkPage);
        }
    }

    @Override
    public boolean clearDefaultPlayList(String houseId) {
        musicDefaultRepository.destroyAll(houseId);
        return true;
    }

    /**
     * 往默认歌单里加东西，同时把「来源」记下来，供定时同步用。
     *
     * - 传歌单 id：登记同步源，并保存这个源本次拉到的曲目快照
     * - 传 *歌曲id：作为管理员手动单曲，单独存一份，同步时永不删除
     *
     * @return 本次真正新加入歌单的曲目数
     */
    @Override
    public Integer addDefaultPlayList(String houseId, String[] playlistIds, String source) {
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
                String[] list = "qq".equals(source) ? this.searchQQGD(id) : this.searchWYGD(id);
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

    @Override
    public int[] syncDefaultPlaylist(String houseId) {
        Set<String> sources = musicDefaultRepository.sources(houseId);
        if (sources.isEmpty()) {
            return new int[]{0, 0};
        }
        boolean removalsTrusted = true;
        StringBuilder errors = new StringBuilder();
        for (String source : sources) {
            String[] tracks = this.fetchDefaultPlaylistSource(source);
            if (tracks == null) {
                log.warn("默认歌单同步失败: house={}, source={}", houseId, source);
                if (!musicDefaultRepository.hasSourceMembers(houseId, source)) {
                    // 这个源从来没有成功拉到过，无法判断它现在该有哪些歌，本轮一律不删
                    removalsTrusted = false;
                }
                if (errors.length() > 0) {
                    errors.append("；");
                }
                errors.append(source).append(" 拉取失败");
                continue;
            }
            musicDefaultRepository.replaceSourceMembers(houseId, source, tracks);
        }
        int[] diff = this.reconcileDefaultPlaylist(houseId, removalsTrusted);
        musicDefaultRepository.setLastSync(houseId, System.currentTimeMillis(), errors.toString());
        if (diff[0] != 0 || diff[1] != 0) {
            log.info("默认歌单同步完成: house={}, 新增 {} 首, 移除 {} 首", houseId, diff[0], diff[1]);
            sessionService.send(MessageType.NOTICE, Response.success((Object) null,
                    "默认歌单已同步：新增 " + diff[0] + " 首，移除 " + diff[1] + " 首"), houseId);
        }
        return diff;
    }

    /**
     * 把「同步源快照 ∪ 手动单曲」同步到默认歌单成员集合里。
     * 新增的曲目会自动加入本轮待播；被删除的曲目同时从本轮里摘掉。
     *
     * @param allowRemove false 时只新增不删除（同步源拉取失败、或还没有任何来源的老数据）
     * @return {新增数, 移除数}
     */
    private synchronized int[] reconcileDefaultPlaylist(String houseId, boolean allowRemove) {
        Set<String> desired = new HashSet<>();
        for (String src : musicDefaultRepository.sources(houseId)) {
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
            return this.searchWYGD(id);
        }
        if ("qq".equals(type)) {
            return this.searchQQGD(id);
        }
        return null;
    }

    @Override
    public Long playlistSize(String houseId) {
        return musicDefaultRepository.size(houseId);
    }

    @Override
    public Map<String, Object> defaultPlaylistInfo(String houseId) {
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

    @Override
    public Integer removeDefaultPlaylistSource(String houseId, String source) {
        if (source == null || source.trim().isEmpty()) {
            return 0;
        }
        musicDefaultRepository.removeSource(houseId, source.trim());
        int[] diff = this.reconcileDefaultPlaylist(houseId, true);
        log.info("移除默认歌单同步源: house={}, source={}, 移除 {} 首", houseId, source, diff[1]);
        return diff[1];
    }

}
