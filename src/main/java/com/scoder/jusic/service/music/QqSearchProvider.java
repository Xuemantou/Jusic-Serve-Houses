package com.scoder.jusic.service.music;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.*;
import com.scoder.jusic.util.StringUtils;
import java.util.*;
import kong.unirest.HttpResponse;
import kong.unirest.Unirest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Qq 音源的搜索和分页。 */
@Service
@RequiredArgsConstructor
@Slf4j
class QqSearchProvider implements MusicSearchProvider {
    private final JusicProperties jusicProperties;

    public HulkPage searchTracks(Music music,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/search?key=")
                .append(StringUtils.encodeString(music.getName()))
                .append("&pageNo=").append(hulkPage.getPageIndex())
                .append("&pageSize=").append(hulkPage.getPageSize());
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString()).asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("list");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++){
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    String albummid = jsonObject.getString("albummid");
                    buildJSONObject.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    JSONArray singerArray = jsonObject.getJSONArray("singer");
                    int singerSize = singerArray.size();
                    String singerNames = "";
                    for(int j = 0; j < singerSize; j++){
                        singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                    }
                    if(singerNames.endsWith("&")){
                        singerNames = singerNames.substring(0,singerNames.length()-1);
                    }
                    buildJSONObject.put("artist",singerNames);
                    String songname = jsonObject.getString("songname");
                    buildJSONObject.put("name",songname);
                    String songmid = jsonObject.getString("songmid");
                    buildJSONObject.put("id",songmid);
                    int interval = jsonObject.getInteger("interval");
                    buildJSONObject.put("duration",interval*1000);
                    JSONObject privilege = new JSONObject();
                    privilege.put("st",1);
                    privilege.put("fl",1);
                    buildJSONObject.put("privilege",privilege);

                    JSONObject album = new JSONObject();
                    album.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    String albumid = jsonObject.getString("albumid");
                    String albumname = jsonObject.getString("albumname");
                    album.put("id",albumid);
                    album.put("name",albumname);
                    buildJSONObject.put("album",album);
                    buildJSONArray.add(buildJSONObject);
                }
                Integer count = responseJsonObject.getJSONObject("data").getInteger("total");
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    public HulkPage playlistTracks(String id,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/songlist?id=")
                .append(id);
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString())
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("songlist");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                int offset = (hulkPage.getPageIndex()-1)*hulkPage.getPageSize();
                int pages = (size+hulkPage.getPageSize()-1)/hulkPage.getPageSize();
                if(hulkPage.getPageIndex() > pages){
                    List list = JSONObject.parseObject(JSONObject.toJSONString(new JSONArray()), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(size);
                    return  hulkPage;
                }
                for(int i = offset; i < (hulkPage.getPageIndex()==pages?size:hulkPage.getPageIndex()*hulkPage.getPageSize()); i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    String albummid = jsonObject.getString("albummid");
                    buildJSONObject.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    JSONArray singerArray = jsonObject.getJSONArray("singer");
                    int singerSize = singerArray.size();
                    String singerNames = "";
                    for(int j = 0; j < singerSize; j++){
                        singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                    }
                    if(singerNames.endsWith("&")){
                        singerNames = singerNames.substring(0,singerNames.length()-1);
                    }
                    buildJSONObject.put("artist",singerNames);
                    String songname = jsonObject.getString("songname");
                    buildJSONObject.put("name",songname);
                    String songmid = jsonObject.getString("songmid");
                    buildJSONObject.put("id",songmid);
                    int interval = jsonObject.getInteger("interval");
                    buildJSONObject.put("duration",interval*1000);
                    JSONObject privilege = new JSONObject();
                    privilege.put("st",1);
                    privilege.put("fl",1);
                    buildJSONObject.put("privilege",privilege);

                    JSONObject album = new JSONObject();
                    album.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    String albumid = jsonObject.getString("albumid");
                    String albumname = jsonObject.getString("albumname");
                    album.put("id",albumid);
                    album.put("name",albumname);
                    buildJSONObject.put("album",album);
                    buildJSONArray.add(buildJSONObject);
                }
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(size);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    public HulkPage topTracks(HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/top?id=26")
                .append("&pageNo=").append(hulkPage.getPageIndex())
                .append("&pageSize=").append(hulkPage.getPageSize());
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString())
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                responseJsonObject = responseJsonObject.getJSONObject("data");
                JSONArray data = responseJsonObject.getJSONArray("list");
                Integer count = responseJsonObject.getInteger("total");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    String albummid = jsonObject.getString("albumMid");
                    buildJSONObject.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    JSONArray singerArray = jsonObject.getJSONArray("singer");
                    int singerSize = singerArray.size();
                    String singerNames = "";
                    for(int j = 0; j < singerSize; j++){
                        singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                    }
                    if(singerNames.endsWith("&")){
                        singerNames = singerNames.substring(0,singerNames.length()-1);
                    }
                    buildJSONObject.put("artist",singerNames);
                    String songname = jsonObject.getString("name");
                    buildJSONObject.put("name",songname);
                    String songmid = jsonObject.getString("mid");
                    buildJSONObject.put("id",songmid);
                    int interval = jsonObject.getInteger("interval");
                    buildJSONObject.put("duration",interval*1000);
                    JSONObject privilege = new JSONObject();
                    privilege.put("st",1);
                    privilege.put("fl",1);
                    buildJSONObject.put("privilege",privilege);

                    JSONObject album = new JSONObject();
                    album.put("picture_url","https://y.gtimg.cn/music/photo_new/T002R300x300M000"+albummid+".jpg");
                    JSONObject albumObject = jsonObject.getJSONObject("album");
                    String albumid = albumObject.getString("mid");
                    String albumname = albumObject.getString("name");
                    album.put("id",albumid);
                    album.put("name",albumname);
                    buildJSONObject.put("album",album);
                    buildJSONArray.add(buildJSONObject);
                }
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    /**
     * QQ歌单搜索
     * @param songList
     * @param hulkPage
     * @return
     */
    public HulkPage searchPlaylists(SongList songList, HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/search?t=2&key=")
                .append(StringUtils.encodeString(songList.getName()))
                .append("&pageNo=").append(hulkPage.getPageIndex())
                .append("&pageSize=").append(hulkPage.getPageSize());
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString()).asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("list");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++){
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("dissname"));
                    buildJSONObject.put("desc",jsonObject.getString("introduction"));
                    buildJSONObject.put("id",jsonObject.getString("dissid"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("imgurl"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("listennum"));
                    buildJSONObject.put("bookCount",null);
                    JSONObject creator = jsonObject.getJSONObject("creator");
                    buildJSONObject.put("creator",creator.getString("name"));
                    buildJSONObject.put("creatorUid",creator.getString("qq"));
                    buildJSONObject.put("songCount",jsonObject.getInteger("song_count"));
                    buildJSONArray.add(buildJSONObject);
                }
                Integer count = responseJsonObject.getJSONObject("data").getInteger("total");
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    public HulkPage browsePlaylists(HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/songlist/list?category=10000000")
                .append("&pageNo=").append(hulkPage.getPageIndex())
                .append("&pageSize=").append(hulkPage.getPageSize());
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString())
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("list");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++){
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("dissname"));
                    buildJSONObject.put("desc",jsonObject.getString("introduction"));
                    buildJSONObject.put("id",jsonObject.getString("dissid"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("imgurl"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("listennum"));
                    buildJSONObject.put("bookCount",null);
                    JSONObject creator = jsonObject.getJSONObject("creator");
                    buildJSONObject.put("creator",creator.getString("name"));
                    buildJSONObject.put("creatorUid",creator.getString("qq"));
                    buildJSONObject.put("songCount",null);
                    buildJSONArray.add(buildJSONObject);
                }
                Integer count = responseJsonObject.getJSONObject("data").getInteger("total");
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    public HulkPage userPlaylists(SongList songList,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomainQq())
                .append("/user/songlist?id=")
                .append(songList.getName());
        HttpResponse<String> response = null;
        try {
            response = Unirest.get(url.toString())
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("result") == 100) {
                JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("list");
                int size = data.size();
                int offset = (hulkPage.getPageIndex()-1)*hulkPage.getPageSize();
                int pages = (size+hulkPage.getPageSize()-1)/hulkPage.getPageSize();
                if(hulkPage.getPageIndex() > pages){
                    List list = JSONObject.parseObject(JSONObject.toJSONString(new JSONArray()), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(size);
                    return  hulkPage;
                }
                JSONArray buildJSONArray = new JSONArray();
                JSONObject creatorJson = responseJsonObject.getJSONObject("data").getJSONObject("creator");
                String creator = creatorJson.getString("hostname");
                String creatorUid = creatorJson.getString("hostuin");

                for(int i = offset; i < (hulkPage.getPageIndex()==pages?size:hulkPage.getPageIndex()*hulkPage.getPageSize()); i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("diss_name"));
                    buildJSONObject.put("desc","");
                    buildJSONObject.put("id",jsonObject.getString("tid"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("diss_cover"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("listen_num"));
                    buildJSONObject.put("bookCount",null);
                    buildJSONObject.put("creator",creator);
                    buildJSONObject.put("creatorUid",creatorUid);
                    buildJSONObject.put("songCount",jsonObject.getInteger("song_cnt"));
                    buildJSONArray.add(buildJSONObject);

                }
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(size);
            } else {
                log.info("音乐搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }
}
