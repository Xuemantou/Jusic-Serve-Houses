package com.scoder.jusic.service.music;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.*;
import java.util.*;
import kong.unirest.HttpResponse;
import kong.unirest.Unirest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Netease 音源的搜索和分页。 */
@Service
@RequiredArgsConstructor
@Slf4j
class NeteaseSearchProvider implements MusicSearchProvider {
    private final JusicProperties jusicProperties;
    private final NeteaseAccountService account;

    public HulkPage searchTracks(Music music,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/search");
        HttpResponse<String> response = null;
        String cookie = account.getCookie();
        Integer failCount = 0;
        while (failCount < 2) {
            try {
                if(failCount.equals(0)){
                    cookie = "";
                }else{
                    cookie = account.getCookie();
                }
                response = Unirest.post(url.toString()).queryString("keywords",music.getName()).queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",cookie)
                        .asString();
                JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
                if (responseJsonObject.getInteger("code") == 200) {
                    JSONArray data = responseJsonObject.getJSONObject("result").getJSONArray("songs");
                    int size = data.size();
                    JSONArray buildJSONArray = new JSONArray();
                    for(int i = 0; i < size; i++){
                        JSONObject jsonObject = data.getJSONObject(i);
                        JSONObject buildJSONObject = new JSONObject();
                        JSONObject albumObject = jsonObject.getJSONObject("album");
                        JSONArray singerArray = jsonObject.getJSONArray("artists");
                        int singerSize = singerArray.size();
                        String singerNames = "";
                        for(int j = 0; j < singerSize; j++){
                            singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                        }
                        if(singerNames.endsWith("&")){
                            singerNames = singerNames.substring(0,singerNames.length()-1);
                        }
                        buildJSONObject.put("picture_url","");
                        buildJSONObject.put("artist",singerNames);
                        String songname = jsonObject.getString("name");
                        buildJSONObject.put("name",songname);
                        String songmid = jsonObject.getString("id");
                        buildJSONObject.put("id",songmid);
                        int interval = jsonObject.getInteger("duration");
                        buildJSONObject.put("duration",interval);
                        JSONObject privilege = new JSONObject();
                        int fee = jsonObject.getInteger("fee");
                        privilege.put("st",1);
                        privilege.put("fl",1);
                        buildJSONObject.put("privilege",privilege);

                        JSONObject album = new JSONObject();
                        album.put("picture_url","");
                        String albumid = albumObject.getString("id");
                        String albumname = albumObject.getString("name");
                        album.put("id",albumid);
                        album.put("name",albumname);
                        buildJSONObject.put("album",album);
                        buildJSONArray.add(buildJSONObject);
                    }
                    Integer count = responseJsonObject.getJSONObject("result").getInteger("songCount");
                    List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(count);
                    return hulkPage;
                } else {
                    log.info("音乐搜索接口异常, 请检查音乐服务");
                    failCount++;
                }
            } catch (Exception e) {
                log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
                failCount++;
            }
        }

        return hulkPage;
    }

    public HulkPage searchRadioStations(Music music,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/search");
        HttpResponse<String> response = null;
        String cookie = account.getCookie();
        Integer failCount = 0;
        while (failCount < 2) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = account.getCookie();
                }
                response = Unirest.post(url.toString()).queryString("keywords",music.getName()).queryString("type",2000).queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",cookie)
                        .asString();
                JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
                if (responseJsonObject.getInteger("code") == 200) {
                    JSONArray data = responseJsonObject.getJSONObject("data").getJSONArray("resources");
                    int size = data.size();
                    JSONArray buildJSONArray = new JSONArray();
                    for(int i = 0; i < size; i++){
                        JSONObject jsonObject = data.getJSONObject(i);
                        JSONObject buildJSONObject = new JSONObject();
                        JSONObject baseInfoObject = jsonObject.getJSONObject("baseInfo");
                        JSONObject albumObject = baseInfoObject.getJSONObject("mainSong").getJSONObject("album");
                        JSONObject djObject = baseInfoObject.getJSONObject("dj");
                        String singerNames = djObject.getString("nickname");
                        buildJSONObject.put("picture_url",baseInfoObject.getString("coverUrl"));
                        buildJSONObject.put("artist",singerNames);
                        String songname = baseInfoObject.getString("name");
                        buildJSONObject.put("name",songname);
                        String songmid = jsonObject.getString("resourceId");
                        buildJSONObject.put("id",songmid);
                        int interval = baseInfoObject.getJSONObject("mainSong").getInteger("duration");
                        buildJSONObject.put("duration",interval);
                        JSONObject privilege = new JSONObject();
                        privilege.put("st",1);
                        privilege.put("fl",1);
                        buildJSONObject.put("privilege",privilege);

                        JSONObject album = new JSONObject();
                        album.put("picture_url","");
                        String albumid = albumObject.getString("id");
                        String albumname = jsonObject.getString("name");
                        album.put("id",albumid);
                        album.put("name",albumname);
                        buildJSONObject.put("album",album);
                        buildJSONArray.add(buildJSONObject);
                    }
                    Integer count = responseJsonObject.getJSONObject("data").getInteger("totalCount");
                    List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(count);
                    return hulkPage;
                } else {
                    log.info("音乐搜索接口异常, 请检查音乐服务");
                    failCount++;
                }
            } catch (Exception e) {
                log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
                failCount++;
            }
        }

        return hulkPage;
    }

    /**
     * 网易歌单
     * @param id
     * @param hulkPage
     * @return
     */
    public HulkPage playlistTracks(String id,HulkPage hulkPage) {
        HttpResponse<String> response = null;
        try {

            response = Unirest.post(jusicProperties.getMusicServeDomain() + "/playlist/detail").queryString("id",id).queryString("cookie",account.getCookie())
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONObject("playlist").getJSONArray("trackIds");
                int size = data.size();
                int offset = (hulkPage.getPageIndex()-1)*hulkPage.getPageSize();
                int pages = (size+hulkPage.getPageSize()-1)/hulkPage.getPageSize();
                if(hulkPage.getPageIndex() > pages){
                    List list = JSONObject.parseObject(JSONObject.toJSONString(new JSONArray()), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(size);
                    return  hulkPage;
                }
                Set<String> ids = new LinkedHashSet<>();
                for(int i = offset; i < (hulkPage.getPageIndex()==pages?size:hulkPage.getPageIndex()*hulkPage.getPageSize()); i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    ids.add(jsonObject.getString("id"));
                }
                if(ids.size() > 0){
                    String idsStr = String.join(",",ids);
                    List list = JSONObject.parseObject(JSONObject.toJSONString( getWYMusicsById(idsStr)), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(size);
                }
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
     * 网易电台
     * @param id
     * @param hulkPage
     * @return
     */
    public HulkPage radioPrograms(String id,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/dj/program");
        HttpResponse<String> response = null;
        try {
            response = Unirest.post(url.toString()).queryString("rid",id).queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",account.getCookie())
                    .asString();

            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONArray("programs");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++){
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    JSONObject albumObject = jsonObject.getJSONObject("mainSong").getJSONObject("album");
                    JSONObject djObject = jsonObject.getJSONObject("dj");
                    String singerNames = djObject.getString("nickname");
                    buildJSONObject.put("picture_url",jsonObject.getString("coverUrl"));
                    buildJSONObject.put("artist",singerNames);
                    String songname = jsonObject.getString("name");
                    buildJSONObject.put("name",songname);
                    String songmid = jsonObject.getString("id");
                    buildJSONObject.put("id",songmid);
                    int interval = jsonObject.getInteger("duration");
                    buildJSONObject.put("duration",interval);
                    JSONObject privilege = new JSONObject();
                    privilege.put("st",1);
                    privilege.put("fl",1);
                    buildJSONObject.put("privilege",privilege);

                    JSONObject album = new JSONObject();
                    album.put("picture_url","");
                    String albumid = albumObject.getString("id");
                    String albumname = jsonObject.getString("name");
                    album.put("id",albumid);
                    album.put("name",albumname);
                    buildJSONObject.put("album",album);
                    buildJSONArray.add(buildJSONObject);
                }
                Integer count = responseJsonObject.getInteger("count");
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
            } else {
                log.info("电台节目搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("电台节目搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    public HulkPage searchPlaylists(SongList songList, HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/search");
        HttpResponse<String> response = null;
        String cookie = account.getCookie();
        Integer failCount = 0;
        while (failCount < 2) {
            if(failCount.equals(1)){
                cookie = account.getCookie();
            }else{
                cookie = "";
            }
            try {
                response = Unirest.post(url.toString()).queryString("type",1000).queryString("keywords",songList.getName()).queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",cookie)
                        .asString();
                JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
                if (responseJsonObject.getInteger("code") == 200) {
                    JSONArray data = responseJsonObject.getJSONObject("result").getJSONArray("playlists");
                    int size = data.size();
                    JSONArray buildJSONArray = new JSONArray();
                    for(int i = 0; i < size; i++){
                        JSONObject jsonObject = data.getJSONObject(i);
                        JSONObject buildJSONObject = new JSONObject();
                        buildJSONObject.put("name",jsonObject.getString("name"));
                        buildJSONObject.put("desc",jsonObject.getString("description"));
                        buildJSONObject.put("id",jsonObject.getString("id"));
                        buildJSONObject.put("pictureUrl",jsonObject.getString("coverImgUrl"));
                        buildJSONObject.put("playCount",jsonObject.getInteger("playCount"));
                        buildJSONObject.put("bookCount",jsonObject.getInteger("bookCount"));
                        JSONObject creator = jsonObject.getJSONObject("creator");
                        buildJSONObject.put("creator",creator.getString("nickname"));
                        buildJSONObject.put("creatorUid",creator.getString("userId"));
                        buildJSONObject.put("songCount",jsonObject.getInteger("trackCount"));
                        buildJSONArray.add(buildJSONObject);
                    }
                    Integer count = responseJsonObject.getJSONObject("result").getInteger("playlistCount");
                    List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                    hulkPage.setData(list);
                    hulkPage.setTotalSize(count);
                    return hulkPage;
                } else {
                    log.info("音乐搜索接口异常, 请检查音乐服务");
                    failCount++;
                }
            } catch (Exception e) {
                failCount++;
                log.error("音乐搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
        }

        return hulkPage;
    }

    public HulkPage browsePlaylists(HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/top/playlist");
        HttpResponse<String> response = null;
        try {
            response = Unirest.post(url.toString()).queryString("order","hot").queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",account.getCookie())
                    .asString();


            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONArray("playlists");
                int size = data.size();
                JSONArray buildJSONArray = new JSONArray();
                for(int i = 0; i < size; i++){
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("name"));
                    buildJSONObject.put("desc",jsonObject.getString("description"));
                    buildJSONObject.put("id",jsonObject.getString("id"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("coverImgUrl"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("playCount"));
                    buildJSONObject.put("bookCount",jsonObject.getInteger("subscribedCount"));
                    JSONObject creator = jsonObject.getJSONObject("creator");
                    buildJSONObject.put("creator",creator.getString("nickname"));
                    buildJSONObject.put("creatorUid",creator.getString("userId"));
                    buildJSONObject.put("songCount",jsonObject.getInteger("trackCount"));
                    buildJSONArray.add(buildJSONObject);
                }
                Integer count = responseJsonObject.getInteger("total");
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
                .append(jusicProperties.getMusicServeDomain())
                .append("/user/playlist");
        HttpResponse<String> response = null;
        try {
            response = Unirest.post(url.toString()).queryString("uid",songList.getName()).queryString("cookie",account.getCookie())
                    .asString();

            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONArray("playlist");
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
                for(int i = offset; i < (hulkPage.getPageIndex()==pages?size:hulkPage.getPageIndex()*hulkPage.getPageSize()); i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("name"));
                    buildJSONObject.put("desc",jsonObject.getString("description"));
                    buildJSONObject.put("id",jsonObject.getString("id"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("coverImgUrl"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("playCount"));
                    buildJSONObject.put("bookCount",jsonObject.getInteger("subscribedCount"));
                    JSONObject creator = jsonObject.getJSONObject("creator");
                    buildJSONObject.put("creator",creator.getString("nickname"));
                    buildJSONObject.put("creatorUid",creator.getString("userId"));
                    buildJSONObject.put("songCount",jsonObject.getInteger("trackCount"));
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

    public HulkPage userRadioStations(SongList songList,HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/user/audio");
        HttpResponse<String> response = null;
        try {
            response = Unirest.post(url.toString()).queryString("uid",songList.getName()).queryString("cookie",account.getCookie())
                    .asString();

            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONArray("djRadios");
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
                for(int i = offset; i < (hulkPage.getPageIndex()==pages?size:hulkPage.getPageIndex()*hulkPage.getPageSize()); i++) {
                    JSONObject jsonObject = data.getJSONObject(i);
                    JSONObject buildJSONObject = new JSONObject();
                    buildJSONObject.put("name",jsonObject.getString("name"));
                    buildJSONObject.put("desc",jsonObject.getString("description"));
                    buildJSONObject.put("id",jsonObject.getString("id"));
                    buildJSONObject.put("pictureUrl",jsonObject.getString("picUrl"));
                    buildJSONObject.put("playCount",jsonObject.getInteger("playCount"));
                    buildJSONObject.put("bookCount",jsonObject.getInteger("subCount"));
                    JSONObject creator = jsonObject.getJSONObject("dj");
                    buildJSONObject.put("creator",creator.getString("nickname"));
                    buildJSONObject.put("creatorUid",creator.getString("userId"));
                    buildJSONObject.put("songCount",jsonObject.getInteger("programCount"));
                    buildJSONArray.add(buildJSONObject);

                }
                List list = JSONObject.parseObject(JSONObject.toJSONString(buildJSONArray), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(size);
            } else {
                log.info("电台搜索接口异常, 请检查音乐服务");
                return null;
            }
        } catch (Exception e) {
            log.error("电台搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }
        return hulkPage;
    }

    public HulkPage searchUsers(MusicUser musicUser, HulkPage hulkPage) {
        StringBuilder url = new StringBuilder()
                .append(jusicProperties.getMusicServeDomain())
                .append("/search");
        HttpResponse<String> response = null;
        Integer failCount = 0;
        String cookie = account.getCookie();
        while (failCount < 2) {
            try {
                if(failCount.equals(0)){
                    cookie = "";
                }else{
                    cookie = account.getCookie();
                }
            response = Unirest.post(url.toString()).queryString("type",1002).queryString("keywords",musicUser.getNickname()).queryString("offset",(hulkPage.getPageIndex()-1)*hulkPage.getPageSize()).queryString("limit",hulkPage.getPageSize()).queryString("cookie",cookie)
                    .asString();
            JSONObject responseJsonObject = JSONObject.parseObject(response.getBody());
            if (responseJsonObject.getInteger("code") == 200) {
                JSONArray data = responseJsonObject.getJSONObject("result").getJSONArray("userprofiles");
                Integer count = responseJsonObject.getJSONObject("result").getInteger("userprofileCount");
                List list = JSONObject.parseObject(JSONObject.toJSONString(data), List.class);
                hulkPage.setData(list);
                hulkPage.setTotalSize(count);
                return hulkPage;
            } else {
                failCount++;
                log.info("网易用户搜索接口异常, 请检查音乐服务");
            }
        } catch (Exception e) {
                failCount++;
            log.error("网易用户搜索接口异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
        }}
        return hulkPage;
    }

    private JSONArray  getWYMusicsById(String ids) {
        HttpResponse<String> response = null;
        JSONArray buildJSONArray = new JSONArray();

        Integer failCount = 0;
        String cookie = account.getCookie();
        while (failCount < jusicProperties.getRetryCount()) {
            try {
                if(failCount.equals(1)){
                    cookie = "";
                }else{
                    cookie = account.getCookie();
                }
                response = Unirest.post(jusicProperties.getMusicServeDomain() + "/song/detail").queryString("ids",ids).queryString("cookie",cookie)
                        .asString();
                if (response.getStatus() != 200) {
                    failCount++;
                } else {
                    JSONObject json = JSONObject.parseObject(response.getBody());
                    if (json.get("code").equals(200)) {
                        buildJSONArray = new JSONArray();
                        JSONArray songs = json.getJSONArray("songs");
                        int size = songs.size();
                        for(int i = 0; i < size; i++){
                            JSONObject jsonObject = songs.getJSONObject(i);
                            JSONObject buildJSONObject = new JSONObject();
                            JSONObject albumJSON = jsonObject.getJSONObject("al");
                            JSONObject album = new JSONObject();
                            String albumid = albumJSON.getString("id");
                            String albumname = albumJSON.getString("name");
                            album.put("id",albumid);
                            album.put("name",albumname);
                            album.put("picture_url",albumJSON.getString("picUrl"));
                            JSONArray singerArray = jsonObject.getJSONArray("ar");
                            int singerSize = singerArray.size();
                            String singerNames = "";
                            for(int j = 0; j < singerSize; j++){
                                singerNames += singerArray.getJSONObject(j).getString("name")+"&";
                            }
                            if(singerNames.endsWith("&")){
                                singerNames = singerNames.substring(0,singerNames.length()-1);
                            }
                            buildJSONObject.put("picture_url","");
                            buildJSONObject.put("artist",singerNames);
                            String songname = jsonObject.getString("name");
                            buildJSONObject.put("name",songname);
                            String songmid = jsonObject.getString("id");
                            buildJSONObject.put("id",songmid);
                            int interval = jsonObject.getInteger("dt");
                            buildJSONObject.put("duration",interval);
                            JSONObject privilege = new JSONObject();
                            int fee = jsonObject.getInteger("fee");
                            privilege.put("st",1);
                            privilege.put("fl",1);
                            buildJSONObject.put("privilege",privilege);

                            buildJSONObject.put("album",album);
                            buildJSONArray.add(buildJSONObject);
                        }
                        return buildJSONArray;
                    }else{
                        return buildJSONArray;
                    }
                }
            } catch (Exception e) {
                failCount++;
                log.error("音乐获取异常, 请检查音乐服务; Exception: [{}]", e.getMessage());
            }
        }

        return buildJSONArray;
    }
}
