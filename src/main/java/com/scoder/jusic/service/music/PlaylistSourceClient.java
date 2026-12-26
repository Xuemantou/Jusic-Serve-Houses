package com.scoder.jusic.service.music;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.configuration.JusicProperties;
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
        try {
            HttpResponse<String> response = Unirest.get(jusicProperties.getMusicServeDomainQq() + "/songlist")
                    .queryString("id", id).asString();
            if (!response.isSuccess()) return null;
            JSONObject body = JSONObject.parseObject(response.getBody());
            if (body.getIntValue("result") != 100) return null;
            return trackIds(body.getJSONObject("data").getJSONArray("songlist"), "songmid", "___qq");
        } catch (Exception e) {
            log.warn("QQ 歌单拉取失败: {} ({})", id, e.getClass().getSimpleName());
            return null;
        }
    }

    String[] fetchNetease(String id) {
        try {
            HttpResponse<String> response = Unirest.post(jusicProperties.getMusicServeDomain() + "/playlist/detail")
                    .queryString("id", id).queryString("cookie", account.getCookie()).asString();
            if (!response.isSuccess()) return null;
            JSONObject body = JSONObject.parseObject(response.getBody());
            if (body.getIntValue("code") != 200) return null;
            return trackIds(body.getJSONObject("playlist").getJSONArray("trackIds"), "id", "");
        } catch (Exception e) {
            log.warn("网易歌单拉取失败: {} ({})", id, e.getClass().getSimpleName());
            return null;
        }
    }

    /** 缺字段或任一条目损坏时保留上次快照。仅明确返回 [] 才表示空歌单。 */
    static String[] trackIds(JSONArray rows, String key, String suffix) {
        if (rows == null) return null;
        String[] ids = new String[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String id = row == null ? null : row.getString(key);
            if (id == null || id.trim().isEmpty()) return null;
            ids[i] = id.trim() + suffix;
        }
        return ids;
    }
}
