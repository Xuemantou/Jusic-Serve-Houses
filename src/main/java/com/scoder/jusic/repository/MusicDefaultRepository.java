package com.scoder.jusic.repository;

import java.util.Set;

/**
 * @author H
 */
public interface MusicDefaultRepository {

    /**
     * destroy
     *
     * @return -
     */
    Boolean destroy(String houseId);

    /**
     * initialize
     *
     * @return -
     */
    Long initialize(String houseId);

    /**
     * size
     *
     * @return -
     */
    Long size(String houseId);

    /**
     * 当前默认歌单的全部成员（keyword：网易云为歌曲 id，QQ 为 id___qq）
     */
    Set<String> members(String houseId);

    /**
     * 某个 keyword 是否还在当前默认歌单里
     */
    boolean contains(String id, String houseId);

    /**
     * 从「本轮还没播过」的集合里弹出一首。
     *
     * @return 本轮还有歌则返回 keyword，本轮已空返回 null（调用方负责重建一轮）
     */
    String cyclePop(String houseId);

    /**
     * 用当前默认歌单成员重建一轮随机顺序。
     *
     * @param lastPlayedId 上一首播过的 keyword，若仍在歌单里则排到本轮最后，避免跨轮连续同曲
     */
    void cycleRefill(String houseId, String lastPlayedId);

    /**
     * 本轮剩余未播数量
     */
    Long cycleSize(String houseId);

    /**
     * 标记一首暂时取不到播放地址的歌，隔离一段时间后再重试。
     */
    void markBad(String id, String houseId);

    /**
     * 这首歌当前是否在隔离期内
     */
    boolean isBad(String id, String houseId);

    void remove(String id,String houseId);

    /**
     * add value
     *
     * @param value ...value
     * @return long
     */
    Long add(String[] value,String houseId);

}
