package com.scoder.jusic.service.music;

import com.scoder.jusic.common.page.HulkPage;
import com.scoder.jusic.common.page.Page;
import com.scoder.jusic.model.Music;
import com.scoder.jusic.model.MusicUser;
import com.scoder.jusic.model.SongList;

import java.util.List;

/** 音源搜索能力。各音源只实现自己支持的查询类型。 */
public interface MusicSearchProvider {
    HulkPage searchTracks(Music music, HulkPage page);

    default HulkPage playlistTracks(String id, HulkPage page) { throw new UnsupportedOperationException("playlistTracks is not supported"); }
    default HulkPage topTracks(HulkPage page) { throw new UnsupportedOperationException("topTracks is not supported"); }
    default HulkPage searchRadioStations(Music music, HulkPage page) { throw new UnsupportedOperationException("searchRadioStations is not supported"); }
    default HulkPage radioPrograms(String id, HulkPage page) { throw new UnsupportedOperationException("radioPrograms is not supported"); }
    default Page<List<SongList>> searchPlaylists(SongList query, HulkPage page) { throw new UnsupportedOperationException("searchPlaylists is not supported"); }
    default HulkPage browsePlaylists(HulkPage page) { throw new UnsupportedOperationException("browsePlaylists is not supported"); }
    default HulkPage userPlaylists(SongList query, HulkPage page) { throw new UnsupportedOperationException("userPlaylists is not supported"); }
    default HulkPage userRadioStations(SongList query, HulkPage page) { throw new UnsupportedOperationException("userRadioStations is not supported"); }
    default Page<List<MusicUser>> searchUsers(MusicUser query, HulkPage page) { throw new UnsupportedOperationException("searchUsers is not supported"); }

}
