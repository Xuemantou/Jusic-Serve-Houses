package com.scoder.jusic.service.music;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.Album;
import com.scoder.jusic.model.Music;
import java.util.stream.Collectors;
import kong.unirest.Unirest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 读取 AI 音源的播放列表并转换为统一曲目模型。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiTrackService {
    private final JusicProperties jusicProperties;

    public Music getAIMusic(String id) {
        Music music = null;
        String listStr = null;
        try {
            listStr = Unirest.get(jusicProperties.getAiUrl()).asString().getBody();
        } catch (Exception e) {
            log.error("访问ai播放列表失败，message:[{}]",e.getMessage());
        }
        if(listStr == null || "".equals(listStr)) {
            return null;
        }
        JSONObject result = JSONObject.parseObject(listStr);
        Integer virTotal = result.getInteger("num_total_results");
        if(virTotal == null || virTotal < 1){
            return null;
        }
        JSONArray musicList = result.getJSONArray("playlists");
        JSONArray mergedPlaylistClips = musicList.stream()
                .flatMap(obj -> ((JSONObject) obj).getJSONArray("playlist_clips").stream())
                .collect(Collectors.toCollection(JSONArray::new));
        JSONObject data = null;
        for(int i = 0; i < mergedPlaylistClips.size(); i++){
            JSONObject temp = mergedPlaylistClips.getJSONObject(i).getJSONObject("clip");
            if(temp.getString("id").equals(id)){
                data = temp;
            }
        }
        if(data == null){
            return null;
        }
        music = new Music();
        music.setSource("ai");
        String songId = data.getString("id");
        music.setId(songId);
        JSONObject metaData = data.getJSONObject("metadata");
        String lyrics = metaData.getString("prompt");
        music.setLyric(lyrics);
        String name = data.getString("title");
        music.setName(name);
        String singerNames = data.getString("display_name");
        music.setArtist(singerNames);
        String url = data.getString("audio_url");
        music.setUrl(url);
        Double durationDouble = metaData.getDouble("duration");
        durationDouble = durationDouble*1000;
        long duration = durationDouble.longValue();
        music.setDuration(duration);
        Album album = new Album();
        album.setId(0);
        album.setName(music.getName());
        album.setArtist(singerNames);
        album.setPictureUrl(data.getString("image_url"));
        music.setAlbum(album);
        music.setPictureUrl(data.getString("image_url"));
        return music;
    }
}
