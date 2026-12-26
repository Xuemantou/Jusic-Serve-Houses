package com.scoder.jusic.service.imp;

import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.common.page.Page;
import com.scoder.jusic.model.*;
import com.scoder.jusic.repository.*;
import com.scoder.jusic.service.MusicService;
import com.scoder.jusic.service.music.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 保留原有音乐服务入口，处理房间点歌队列、投票和切歌。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MusicServiceImpl implements MusicService {
    private final MusicPickRepository musicPickRepository;
    private final MusicPlayingRepository musicPlayingRepository;
    private final MusicVoteRepository musicVoteRepository;
    private final SessionRepository sessionRepository;
    private final MusicBlackRepository musicBlackRepository;
    private final ConfigRepository configRepository;
    private final PlaylistRotationService rotation;
    private final TrackService tracks;
    private final NeteaseAccountService account;
    private final MusicSearchService searchService;
    private final DefaultPlaylistService playlists;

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
        }else if (musicPickRepository.size(houseId) < 1) {

            if(result != null && listCircle != null && listCircle){
                result.setIps(new HashSet<>());
            }else{
                result = rotation.nextFromDefaultPlayList(houseId, lastPlayedId);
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

        return result;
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
    public void updateMusicUrl(Music result) {
        tracks.updateMusicUrl(result);
    }

    @Override
    public Music getMusic(String keyword) {
        return tracks.getMusic(keyword);
    }

    @Override
    public Music getQQMusic(Music music) {
        return tracks.getQQMusic(music);
    }

    @Override
    public Music getWYMusic(Music music) {
        return tracks.getWYMusic(music);
    }

    @Override
    public Music getAIMusic(String id) {
        return tracks.getAIMusic(id);
    }

    @Override
    public Music getQQMusicById(String id, String quality) {
        return tracks.getQQMusicById(id, quality);
    }

    @Override
    public Music getWYMusicById(String id, String quality) {
        return tracks.getWYMusicById(id, quality);
    }

    @Override
    public Music getWYDTMusicById(String id, String quality) {
        return tracks.getWYDTMusicById(id, quality);
    }

    @Override
    public String getMusicUrl(String musicId, String quality) {
        return tracks.getMusicUrl(musicId, quality);
    }

    @Override
    public String getQQMusicUrl(String musicId) {
        return tracks.getQQMusicUrl(musicId);
    }

    @Override
    public void netEaseAutoLogin() {
        account.netEaseAutoLogin();
    }

    @Override
    public void neteaseRefreshCookie() {
        account.neteaseRefreshCookie();
    }

    @Override
    public String netEaseLoginByPhone(String phone, String pwd, String md5Pwd, String countryCode) {
        return account.netEaseLoginByPhone(phone, pwd, md5Pwd, countryCode);
    }

    @Override
    public String netEaseLoginByEmail(String email, String pwd, String md5Pwd) {
        return account.netEaseLoginByEmail(email, pwd, md5Pwd);
    }

    @Override
    public void netEaseLoginRefresh() {
        account.netEaseLoginRefresh();
    }

    @Override
    public void setNetEaseCookie(String cookie) {
        account.setNetEaseCookie(cookie);
    }

    @Override
    public HulkPage search(Music music, HulkPage hulkPage) {
        return searchService.search(music, hulkPage);
    }

    @Override
    public Page<List<SongList>> search(SongList songList, HulkPage hulkPage) {
        return searchService.search(songList, hulkPage);
    }

    @Override
    public Page<List<MusicUser>> search(MusicUser musicUser, HulkPage hulkPage) {
        return searchService.search(musicUser, hulkPage);
    }

    @Override
    public boolean clearDefaultPlayList(String houseId) {
        return playlists.clearDefaultPlayList(houseId);
    }

    @Override
    public Integer addDefaultPlayList(String houseId, String[] playlistIds, String source) {
        return playlists.addDefaultPlayList(houseId, playlistIds, source);
    }

    @Override
    public int[] syncDefaultPlaylist(String houseId) {
        return playlists.syncDefaultPlaylist(houseId);
    }

    @Override
    public Long playlistSize(String houseId) {
        return playlists.playlistSize(houseId);
    }

    @Override
    public Map<String, Object> defaultPlaylistInfo(String houseId) {
        return playlists.defaultPlaylistInfo(houseId);
    }

    @Override
    public Integer removeDefaultPlaylistSource(String houseId, String source) {
        return playlists.removeDefaultPlaylistSource(houseId, source);
    }
}
