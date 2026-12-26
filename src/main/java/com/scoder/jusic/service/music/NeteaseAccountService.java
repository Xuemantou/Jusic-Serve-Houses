package com.scoder.jusic.service.music;

import cn.hutool.core.util.ReUtil;
import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.*;
import com.scoder.jusic.repository.*;
import com.scoder.jusic.util.NeteaseMusicLoginRefresher;
import kong.unirest.HttpResponse;
import kong.unirest.Unirest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 统一维护网易云登录状态及定时刷新。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NeteaseAccountService {
    private final JusicProperties jusicProperties;
    private final RetainKeyRepository retainKeyRepository;

    private volatile String cookieValue = "";

    public String getCookie() {
        return cookieValue;
    }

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
                    cookieValue = tempCookie;
                }
                // 刷新登录态，并把网易返回的新 cookie 回写，否则这次刷新等于白做
                String newCookie = NeteaseMusicLoginRefresher.refresh(retainKey.getNeteaseCookie());
                if(!org.springframework.util.StringUtils.isEmpty(newCookie)){
                    retainKey.setNeteaseCookie(newCookie);
                    retainKeyRepository.updateRetainKey(retainKey);
                    String refreshed = ReUtil.get("MUSIC_U=(.*?);", newCookie, 0);
                    if(!org.springframework.util.StringUtils.isEmpty(refreshed)){
                        cookieValue = refreshed;
                    }
                    log.info("网易 cookie 已刷新并回写 Redis");
                }else{
                    // 没拿到新 cookie 不一定代表失效（MUSIC_U 通常长期不变），
                    // 真正的失效由取歌时的 freeTrialInfo 检测兜底告警
                    log.warn("网易 cookie 刷新未返回新 cookie，留意试听告警");
                }
            }
    }

    public String netEaseLoginByPhone(String phone, String pwd, String md5Pwd, String countryCode) {
        HttpResponse<String> response = null;
        Integer failCount = 0;

        while (failCount < jusicProperties.getRetryCount()) {
            try {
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
                    if (jsonObject.get("code").equals(200)) {
                        String cookie = jsonObject.getString("cookie");
                        cookieValue = cookie;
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

    public String netEaseLoginByEmail(String email, String pwd, String md5Pwd) {
        HttpResponse<String> response = null;
        Integer failCount = 0;

        while (failCount < jusicProperties.getRetryCount()) {
            try {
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
                    if (jsonObject.get("code").equals(200)) {
                        String cookie = jsonObject.getString("cookie");
                        if(!org.springframework.util.StringUtils.isEmpty(cookie)){
                            String tempCOOKIE = ReUtil.get("MUSIC_U=(.*?);", cookie.toString(), 0);
                            if(!org.springframework.util.StringUtils.isEmpty(tempCOOKIE)){
                                cookieValue = tempCOOKIE;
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

    public void netEaseLoginRefresh() {
        HttpResponse<String> response = null;
        Integer failCount = 0;

            try {

                response = Unirest.get(jusicProperties.getMusicServeDomain() + "/login/refresh" )
                        .asString();


            } catch (Exception e) {
                failCount++;
                log.error("网易音乐刷新异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }

    }

    public void setNetEaseCookie(String cookie) {
        // 匹配到分号或串尾都算：手工填的 cookie 常常不带结尾分号
        String musicU = ReUtil.get("MUSIC_U=[^;]*", cookie, 0);
        if(!org.springframework.util.StringUtils.isEmpty(musicU)){
            cookieValue = musicU.endsWith(";") ? musicU : musicU + ";";
        }
        RetainKey retainKeyNew = new RetainKey();
        retainKeyNew.setIsUsed(true);
        retainKeyNew.setCreateTime(System.currentTimeMillis());
        retainKeyNew.setKey(jusicProperties.getWyAccount());
        retainKeyNew.setNeteaseCookie(cookie);
        retainKeyRepository.addRetainKey(retainKeyNew);
    }
}
