package com.scoder.jusic.service;

import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.common.page.Page;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.model.MusicUser;
import com.scoder.jusic.model.SongList;

import java.util.LinkedList;
import java.util.List;

/**
 * @author H
 */
public interface MusicService {

    /**
     * 接收点歌请求，推送点歌信息
     *
     * @param sessionId session id
     * @param request   music info
     * @return music info
     */
    Music toPick(String sessionId, Music request,String houseId, String source);

    Music toPick(Music request,String houseId);


    /**
     * get pick list
     *
     * @return linked list
     */
    LinkedList<Music> getPickList(String houseId);

    /**
     * 切歌
     *
     * @return 将要播放的音乐
     */
    Music musicSwitch(String houseId);

    List<Music> getPickListNoPlaying(String houseId);

    LinkedList<Music> getSortedPickList(List<Music> musicList,String houseId);

    Music getPlaying(String houseId);
    /**
     * 修改点歌列表顺序
     *
     * @param musicList -
     * @return -
     */
    Long modifyPickOrder(LinkedList<Music> musicList,String houseId);

    /**
     * 投票
     *
     * @param sessionId session id
     * @return 0：投票失败，已经参与过。1：投票成功
     */
    Long vote(String sessionId,String houseId);

    /**
     * 从集合中获取参与投票的人数
     *
     * @return 参与投票的人数
     */
    Long getVoteCount(String houseId);

    /**
     * get music
     *
     * @param keyword keyword
     * @return music
     */
    Music getMusic(String keyword);

    Music getQQMusic(Music music);
    Music getWYMusic(Music music);

    Music getAIMusic(String id);

    Music getWYMusicById(String id,String quality);

    Music getQQMusicById(String id,String quality);

    Music getWYDTMusicById(String id,String quality);

    /**
     * get music url
     *
     * @param musicId music id
     * @return url
     */
    String getMusicUrl(String musicId,String quality);

    String getQQMusicUrl(String musicId);

    /**
     * 删除音乐
     *
     * @param music music
     */
    boolean deletePickMusic(Music music,String houseId);
    /**
     * top pick music
     *
     * @param music -
     */
    void topPickMusic(Music music,String houseId);

    /**
     * black
     *
     * @param id music id
     * @return -
     */
    Long black(String id,String houseId);

    /**
     * un black
     *
     * @param id music id
     * @return -
     */
    Long unblack(String id,String houseId);

    /**
     * is black?
     *
     * @param id music id
     * @return -
     */
    boolean isBlack(String id,String houseId);

    /**
     * is picked ?
     *
     * @param id music id
     * @return
     */
    boolean isPicked(String id,String houseId);

    Object[] getMusicById(String id,String houseId);

        /**
         * search music
         * @param music music
         * @param hulkPage page
         * @return list
         */
    Page<List<Music>> search(Music music, HulkPage hulkPage);

    boolean clearPlayList(String houseId);

    String showBlackMusic(String houseId);

    Page<List<SongList>> search(SongList songList, HulkPage hulkPage);

    Page<List<MusicUser>> search(MusicUser musicUser, HulkPage hulkPage);

    boolean clearDefaultPlayList(String houseId);

    Integer addDefaultPlayList(String houseId,String[] playlistIds,String source);

    /**
     * 按已配置的同步源重新拉取默认歌单，做差异更新。
     * 任意一个源拉取失败都不会删除歌曲（只做新增），避免接口抖动把歌单清空。
     *
     * @return {新增数, 移除数}
     */
    int[] syncDefaultPlaylist(String houseId);

    /**
     * 默认歌单管理面板用的结构化信息：成员数、同步源及各自曲目数、
     * 手动单曲数、本轮剩余待播、上次同步时间/错误。
     */
    java.util.Map<String, Object> defaultPlaylistInfo(String houseId);

    /**
     * 取消一个同步源，并把它贡献的歌曲从默认歌单里移除。
     *
     * @return 移除的歌曲数
     */
    Integer removeDefaultPlaylistSource(String houseId, String source);

    Long playlistSize(String houseId);

    void updateMusicUrl(Music result);

    String netEaseLoginByPhone(String phone,String pwd,String md5Pwd,String countryCode);

    String netEaseLoginByEmail(String email,String pwd,String md5Pwd);

    void netEaseLoginRefresh();

    void setNetEaseCookie(String cookie);

    Long noDefaultPlaylistSize(String houseId);

   void netEaseAutoLogin();
   void neteaseRefreshCookie();


}
