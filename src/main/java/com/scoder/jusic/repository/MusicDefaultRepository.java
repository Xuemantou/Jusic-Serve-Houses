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

    /**
     * 当前配置的同步源（wy:歌单id / qq:歌单id）
     */
    Set<String> sources(String houseId);

    /**
     * 登记一个同步源（幂等）
     */
    void addSource(String houseId, String source);

    /**
     * 取消一个同步源，并删掉它上次的曲目快照
     */
    void removeSource(String houseId, String source);

    /**
     * 某个同步源上一次成功拉到的曲目快照（快照不存在返回空集合）
     */
    Set<String> sourceMembers(String houseId, String source);

    /**
     * 这个源是否已经成功同步过（用来区分「歌单真的空了」和「还没拉到过」）
     */
    boolean hasSourceMembers(String houseId, String source);

    /**
     * 用最新拉取结果整体替换某个源的曲目快照
     */
    void replaceSourceMembers(String houseId, String source, String[] ids);

    /**
     * 管理员手动加的单曲（不受同步影响）
     */
    Set<String> manualMembers(String houseId);

    /**
     * 记录管理员手动加的单曲（同时并入歌单）
     */
    void addManual(String[] ids, String houseId);

    /**
     * 连同步源、快照、手动曲目、同步状态一起清空（清空默认歌单 / 销毁房间用）
     */
    void destroyAll(String houseId);

    /**
     * 记录一次同步的结果（时间戳 + 错误信息，空串表示成功）
     */
    void setLastSync(String houseId, long time, String error);

    /**
     * 上次同步时间（毫秒），从未同步过返回 null
     */
    Long getLastSync(String houseId);

    /**
     * 上次同步的错误信息，没有则为空串
     */
    String getLastError(String houseId);

    void remove(String id,String houseId);

    /**
     * add value
     *
     * @param value ...value
     * @return long
     */
    Long add(String[] value,String houseId);

}
