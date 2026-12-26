package com.scoder.jusic.service.music;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.*;
import java.util.*;
import java.util.stream.Collectors;
import kong.unirest.Unirest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Ai 音源的搜索和分页。 */
@Service
@RequiredArgsConstructor
@Slf4j
class AiSearchProvider implements MusicSearchProvider {
    private final JusicProperties jusicProperties;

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
    public HulkPage searchTracks(Music music,HulkPage hulkPage) {
        String listStr = null;
        try {
            listStr = Unirest.get(jusicProperties.getAiUrl()).asString().getBody();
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
}
