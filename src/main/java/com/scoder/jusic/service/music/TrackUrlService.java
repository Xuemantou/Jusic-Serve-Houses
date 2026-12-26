package com.scoder.jusic.service.music;

import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.service.MailService;
import com.scoder.jusic.util.QQTrackUrlReq2;
import kong.unirest.HttpResponse;
import kong.unirest.Unirest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 统一管理网易云和 QQ 的播放地址，隔离取链告警和第三方请求细节。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TrackUrlService {
    private final JusicProperties jusicProperties;
    private final NeteaseAccountService account;
    private final QQTrackUrlReq2 qqTrackUrlReq2;
    private final MailService mailService;
    private static final java.util.concurrent.atomic.AtomicLong LAST_TRIAL_WARN = new java.util.concurrent.atomic.AtomicLong(0L);
    private static final long TRIAL_WARN_INTERVAL = 3600_000L;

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
