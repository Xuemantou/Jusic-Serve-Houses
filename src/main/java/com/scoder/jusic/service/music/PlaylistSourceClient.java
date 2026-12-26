package com.scoder.jusic.service.music;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.configuration.JusicProperties;
import java.util.*;
import kong.unirest.HttpResponse;
import kong.unirest.Unirest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 读取歌单中的曲目 ID，供导入和定时同步共用。 */
@Service
@RequiredArgsConstructor
@Slf4j
class PlaylistSourceClient {
    private final JusicProperties jusicProperties;
    private final NeteaseAccountService account;

    String[] fetchQq(String id) {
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

    String[] fetchNetease(String id) {
        HttpResponse<String> response = null;
        ArrayList<String> ids = new ArrayList();
        try {
            response = Unirest.post(jusicProperties.getMusicServeDomain() + "/playlist/detail").queryString("id",id).queryString("cookie",account.getCookie())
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
}
