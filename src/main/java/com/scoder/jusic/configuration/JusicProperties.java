package com.scoder.jusic.configuration;

import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author H
 */
@Component
@ConfigurationProperties(prefix = "jusic")
@Data
@ToString
public class JusicProperties {

    public class SessionContainer{
        private Map<String, ConcurrentHashMap<String,WebSocketSession>> sessionContainer = new ConcurrentHashMap<>();

        public void remove(String houseId){
            sessionContainer.remove(houseId);
        }
        public ConcurrentHashMap<String,WebSocketSession> getHouseSession(String houseId){
            if(sessionContainer.containsKey(houseId)){
                ConcurrentHashMap<String,WebSocketSession> houseSession = sessionContainer.get(houseId);
                if(houseSession == null){
                    houseSession = new ConcurrentHashMap<String,WebSocketSession>();
                    sessionContainer.put(houseId,houseSession);
                }
                return houseSession;
            }else{
                ConcurrentHashMap<String,WebSocketSession> houseSession = new ConcurrentHashMap<String,WebSocketSession>();
                sessionContainer.put(houseId,houseSession);
                return houseSession;
            }
        }

//        public void put(String sessionId,WebSocketSession session,String houseId){
//                if(sessionContainer.containsKey(houseId)){
//                    ConcurrentHashMap<String,WebSocketSession> houseSession = sessionContainer.get(houseId);
//                    if(houseSession == null){
//                        houseSession = new ConcurrentHashMap<String,WebSocketSession>();
//                    }
//                    houseSession.put(sessionId,session);
//                    sessionContainer.put(houseId,houseSession);
//                }else{
//                    ConcurrentHashMap<String,WebSocketSession> houseSession = new ConcurrentHashMap<String,WebSocketSession>();
//                    houseSession.put(sessionId,session);
//                    sessionContainer.put(houseId,houseSession);
//                }
//        }
        public Map<String, ConcurrentHashMap<String,WebSocketSession>> get(){
            return sessionContainer;
        }
    }
    /**
     * 自定义容器，用来装载 session
     */
    private final SessionContainer sessions = new SessionContainer();
    public ConcurrentHashMap<String,WebSocketSession> getSessions(String houseId){
        return sessions.getHouseSession(houseId);
    }
    public SessionContainer getSession(){
        return sessions;
    }
    public void removeSessions(String houseId){
        sessions.remove(houseId);
    }
    /**
     * 音乐到期时间，每首音乐的链接都会有一个失效时间
     */
    private Long musicExpireTime = 1200000L;
    /**
     * 重试次数，从音乐服务那里获取音乐失败的重试机会
     */
    private Integer retryCount = 3;
    /**
     * 投票通过率
     */
    private Float voteRate = 0.3F;
    /**
     * yml file 文件路径名，这是一个默认列表文件
     */
    private String defaultMusicFile;
    /**
     * springboot 在启动的时候将会初始化这个列表，从 defaultListFile 文件中逐行读取
     */
    private static List<String> defaultList = new LinkedList<>();

    public static void setDefaultListByJob(ArrayList<String> list){
        if(list != null && list.size() > 0){
            defaultList.clear();
            defaultList.addAll(list);
        }
    }
    public static List<String> getDefaultListForRepository(){
        if(defaultList.isEmpty()){
            List<String> defaults = new LinkedList<>();
            defaults.add("512359558");
            defaults.add("316686");
            defaults.add("25718007");
            return  defaults;
        }else{
            return defaultList;
        }
    }
    /**
     * root 密码
     */
    private String roleRootPassword = "654321";
    /**
     * admin 密码
     */
    private String roleAdminPassword = "123456";

    /**
     * 网易热门歌曲url
     */
    private String wyTopUrl = "https://music.163.com/discover/toplist?id=3778678";

    private String aiUrl = "https://studio-api.suno.ai/api/trending/metaplaylist";
    /**
     * 音乐服务
     */
    private String musicServeDomain = "http://localhost";
    private String musicServeDomainQq = "http://localhost";

    /**
     * mail send from
     */
    private String mailSendFrom = "18759478272@139.com";
    /**
     * mail send to
     */
    private String mailSendTo = "1040927107@qq.com";

    private String serverJUrl = "https://sc.ftqq.com/SCU64668T909ada7955daadfb64d5e7652b93fb135dad06e659369.send";
    private Integer houseSize = 10;
    private Integer ipHouse = 10;
    /**
     * 创建「房间永存」是否必须提供赞赏订单号（retainKey）。
     *
     * 默认 false：任何部署都能直接创建永久房间，适合自建给朋友用。
     * 设为 true 则恢复原版校验——创建永久房间必须先通过 /house/addRetainKey/{key}
     * 发放订单号，用于「赞赏后解锁」这类运营场景。
     */
    private Boolean retainRequireKey = false;
    private Boolean goodModel = true;
    private Boolean randomModel = false;
    private Boolean musicCircleModel = false;
    private String miniId = "";
    private String miniSecrect = "";
    private String wyAccount = "";
    private String wyPassword = "";
    // 网易云会员 cookie（含 MUSIC_U），配置后启动时自动灌入；留空则沿用 Redis 里的旧登录态
    private String wyCookie = "";
    private Integer playlistSize = 3;
    private Integer foreverlistSize = 33;
    private Boolean listCircleModel = false;
    /**
     * 默认歌单里取不到播放地址的曲子先隔离多久再重试（毫秒），默认 6 小时。
     * 隔离期内本轮/后续选歌会跳过它，避免一首坏歌把每一轮都卡住；到期后自动重试。
     */
    private Long quarantineTime = 21600000L;

    /**
     * 默认歌单兜底音源（按顺序尝试，逗号分隔；目前只实现了 qq，留空或 none 表示关闭）。
     *
     * 只作用于「默认歌单里网易云取不到播放地址（无版权）的曲目」：
     * 用歌名+歌手到兜底音源搜原唱，拿到地址就播那一版；搜不到仍按原逻辑隔离。
     * 预留其他音源：以后接入第二个源时，在 TrackFallbackService#fallbackSourceMusic 里加一个分支即可。
     */
    private List<String> fallbackSources = new ArrayList<>(Collections.singletonList("qq"));

    private String qqUin = "1040927107";
    private String qqMusicKey = "";//需要会员,qqmusic_key可以从Cookie中/客户端的请求体中（comm.authst）获取
    private String qqMusicGuid = "114514";
    private String qqCdnAddr = "http://ws.stream.qqmusic.qq.com/";
    private Integer qqRefreshInterval = 86000;
    public static final String HOUSE_DEFAULT_ID = "DEFAULT";
    public static final String HOUSE_DEFAULT_NAME = "一起听歌吧";
    public static final String HOUSE_DEFAULT_DESC = "永远年轻！永远热泪盈眶！";

    /**
     * redis keys
     */
    @Component
    @ConfigurationProperties(prefix = "jusic.redis.keys")
    @Data
    @ToString
    public static class RedisKeys {

        /**
         * 配置
         */
        private String configHash = "jusic_config";
        /**
         * 存放在线用户
         */
        private String sessionHash = "jusic_session";

        /***
         * 留存码
         */
        private String retainKeyHash = "jusic_retain_key";
        /**
         * 黑名单
         */
        private String sessionBlackHash = "jusic_session_black";
        /**
         * 默认播放列表，如果点歌列表为空则会从这里选出一首推到点歌列表的。
         * 这里存放的全部是 keyword，需要处理一下，拿到 Music info 再存到点歌列表
         */
        private String defaultSet = "jusic_default";
        /**
         * 本轮还没播过的默认歌单曲目（ZSET，score 为随机数）。
         * 一轮之内每首只出现一次；轮空了再按当前成员重新洗牌。
         */
        private String defaultCycle = "jusic_default_cycle";
        /**
         * 默认歌单里暂时取不到播放地址的曲目（ZSET，score 为重试时间戳）。
         */
        private String defaultBad = "jusic_default_bad";
        /**
         * 默认歌单的同步源（SET，元素形如 wy:歌单id / qq:歌单id）。
         */
        private String defaultSources = "jusic_default_sources";
        /**
         * 每个同步源上一次成功拉到的曲目快照（SET，key = 前缀_houseId_源）。
         */
        private String defaultSourceSet = "jusic_default_src";
        /**
         * 管理员手动加的单曲（SET），同步时永不删除。
         */
        private String defaultManual = "jusic_default_manual";
        /**
         * 同步状态（HASH：last_sync / last_error）。
         */
        private String defaultMeta = "jusic_default_meta";
        /**
         * 点歌列表，存放 {@link com.scoder.jusic.model.Music} 对象
         */
        private String pickList = "jusic_pick";
        private String houses = "jusic_houses";

        /**
         * 播放列表，存放 {@link com.scoder.jusic.model.Music} 对象
         */
        private String playingList = "jusic_playing";
        /**
         * 音乐黑名单 id
         */
        private String blackSet = "jusic_black";
        /**
         * 投票集合，用来临时投票切换音乐，存放每个 session 的唯一 id
         */
        private String skipSet = "jusic_skip";

        /**
         * root key, config 子键名
         */
        private String redisRoleRoot = "role_root_password";
        /**
         * admin key, config 子键名
         */
        private String redisRoleAdmin = "role_admin_password";
        /**
         * 音乐最后推送时间, config 子键名
         */
        private String lastMusicPushTime = "last_music_push_time";
        /**
         * 正在播放的音乐时长, config 子键名
         */
        private String lastMusicDuration = "last_music_duration";
        /**
         * 音乐推送开关, config 子键名
         */
        private String switchMusicPush = "switch_music_push";

        private String switchMusicEnable ="switch_music_enable";
        private String searchMusicEnable ="search_music_enable";
        private String goodModel = "good_model";
        private String randomModel = "random_model";
        private String musicCircleModel = "music_circle_model";
        private String listCircleModel = "list_circle_model";

        /**
         * 投票通过率, config 子键名
         */
        private String voteSkipRate = "vote_skip_rate";

        /**
         * B 站直播弹幕点歌：直播间号（空 = 未配置），config 子键名
         */
        private String biliRoomId = "bili_room_id";
        /**
         * 是否在打开房间时自动连接该直播间，config 子键名
         */
        private String biliAutoConnect = "bili_auto_connect";
        /**
         * 弹幕「切歌」需要多少个不同观众才投票，config 子键名
         */
        private String biliSwitchLimit = "bili_switch_limit";
        /**
         * 弹幕连接的租约：同一房间同一时刻只允许一个浏览器在连，key 前缀
         */
        private String biliLease = "jusic_bili_lease";

        private final JusicEnvironment jusicEnvironment;

        public RedisKeys(JusicEnvironment jusicEnvironment) {
            this.jusicEnvironment = jusicEnvironment;
        }

        public String getConfigHash() {
            return this.configHash + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getSessionHash() {
            return this.sessionHash + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getRetainKeyHash() {
            return this.retainKeyHash + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getSessionBlackHash() {
            return this.sessionBlackHash + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getDefaultSet() {
            return this.defaultSet + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getDefaultCycle() {
            return this.defaultCycle + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getDefaultBad() {
            return this.defaultBad + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getDefaultSources() {
            return this.defaultSources + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getDefaultSourceSet() {
            return this.defaultSourceSet + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getDefaultManual() {
            return this.defaultManual + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getDefaultMeta() {
            return this.defaultMeta + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getPickList() {
            return this.pickList + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getHouses() {
            return this.houses + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getPlayingList() {
            return this.playingList + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getBlackSet() {
            return blackSet + "_" + jusicEnvironment.getServerPort()+"_";
        }

        public String getSkipSet() {
            return this.skipSet + "_" + jusicEnvironment.getServerPort()+"_";
        }

        /**
         * 弹幕连接租约的完整 key：谁持有它，谁就是当前那条弹幕连接的主人。
         * 用 setIfAbsent + TTL 做原子抢占和自动过期，不依赖任何用户身份。
         */
        public String getBiliLeaseKey(String houseId) {
            return this.biliLease + "_" + jusicEnvironment.getServerPort() + "_" + houseId;
        }
    }

}
