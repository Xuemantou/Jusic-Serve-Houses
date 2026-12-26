package com.scoder.jusic.service.music;

import com.scoder.jusic.model.Music;
import com.scoder.jusic.model.MusicComparator;
import com.scoder.jusic.model.User;
import com.scoder.jusic.repository.MusicBlackRepository;
import com.scoder.jusic.repository.MusicPickRepository;
import com.scoder.jusic.repository.MusicPlayingRepository;
import com.scoder.jusic.repository.SessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import java.util.*;

/** 队尾最先播放。所有复合队列操作在同一把房间锁内完成，取音源在锁外。 */
@Service
@RequiredArgsConstructor
public class MusicQueueService {
    private final MusicPickRepository picks;
    private final MusicPlayingRepository playing;
    private final SessionRepository sessions;
    private final MusicBlackRepository blacklist;
    private final RoomLocks locks = new RoomLocks();

    public enum PickResult { ADDED, FULL, BLOCKED, DUPLICATE }

    public PickResult enqueue(String sessionId, Music track, String houseId, long limit) {
        synchronized (locks.forHouse(houseId)) {
            if (noDefaultPlaylistSize(houseId) >= limit) return PickResult.FULL;
            if (isBlack(track.getId(), houseId)) return PickResult.BLOCKED;
            if (isPicked(track.getId(), houseId)) return PickResult.DUPLICATE;
            toPick(sessionId, track, houseId, track.getSource());
            return PickResult.ADDED;
        }
    }

    public Music toPick(String sessionId, Music track, String houseId, String source) {
        User user = sessions.getSession(sessionId, houseId);
        track.setSessionId(sessionId);
        track.setPickTime(System.currentTimeMillis());
        track.setSource(source);
        track.setNickName(user == null ? "" : user.getNickName());
        return toPick(track, houseId);
    }

    public Music toPick(Music track, String houseId) {
        synchronized (locks.forHouse(houseId)) {
            picks.leftPush(track, houseId);
            return track;
        }
    }

    Music takeNext(String houseId, boolean random, Music requeue) {
        synchronized (locks.forHouse(houseId)) {
            Music next = random ? playing.randomToPlaying(houseId) : playing.pickToPlaying(houseId);
            if (next != null && requeue != null) {
                requeue.setTopTime(null);
                requeue.setGoodTime(null);
                requeue.setIps(new HashSet<>());
                picks.leftPush(requeue, houseId);
            }
            return next;
        }
    }

    public Long noDefaultPlaylistSize(String houseId) {
        Long size = picks.size(houseId);
        return size == null ? 0L : size;
    }

    public List<Music> getPickListNoPlaying(String houseId) {
        List<Music> stored = picks.getPickMusicList(houseId);
        List<Music> list = stored == null ? new ArrayList<>() : new ArrayList<>(stored);
        list.removeIf(Objects::isNull);
        return list;
    }

    public LinkedList<Music> getPickList(String houseId) {
        synchronized (locks.forHouse(houseId)) {
            return snapshot(getPickListNoPlaying(houseId), houseId);
        }
    }

    private LinkedList<Music> snapshot(List<Music> waiting, String houseId) {
        LinkedList<Music> result = new LinkedList<>();
        for (Music track : waiting) result.addFirst(summary(track));
        Music current = playing.getPlaying(houseId);
        if (current != null) result.addFirst(summary(current));
        return result;
    }

    // 不修改排序用的点赞 IP 或单独推送给播放器的歌词。
    private Music summary(Music track) {
        Music copy = new Music();
        BeanUtils.copyProperties(track, copy, "lyric", "ips");
        copy.setLyric("");
        copy.setIps(null);
        return copy;
    }

    @Value
    public static class LikeResult {
        String name;
        int count;
        boolean added;
        LinkedList<Music> queue;
    }

    public LikeResult like(String id, String ip, String houseId) {
        synchronized (locks.forHouse(houseId)) {
            List<Music> list = getPickListNoPlaying(houseId);
            Music track = find(list, id);
            if (track == null) return null;
            if (track.getIps() == null) track.setIps(new HashSet<>());
            boolean added = track.getIps().add(ip);
            if (added) track.setGoodTime(System.currentTimeMillis());
            return new LikeResult(track.getName(), track.getIps().size(), added,
                    added ? getSortedPickList(list, houseId) : null);
        }
    }

    public LinkedList<Music> getSortedPickList(List<Music> tracks, String houseId) {
        synchronized (locks.forHouse(houseId)) {
            List<Music> list = new ArrayList<>(tracks);
            list.removeIf(Objects::isNull);
            list.sort(new MusicComparator());
            picks.replace(houseId, list);
            return snapshot(list, houseId);
        }
    }

    public Long modifyPickOrder(LinkedList<Music> tracks, String houseId) {
        synchronized (locks.forHouse(houseId)) {
            List<Music> list = new ArrayList<>(tracks);
            list.removeIf(Objects::isNull);
            Collections.reverse(list);
            return picks.replace(houseId, list);
        }
    }

    public boolean deletePickMusic(Music request, String houseId) {
        synchronized (locks.forHouse(houseId)) {
            List<Music> list = getPickListNoPlaying(houseId);
            String owner = request.getSessionId();
            for (Iterator<Music> it = list.iterator(); it.hasNext();) {
                Music track = it.next();
                if (owner != null && !owner.equals(track.getSessionId())) continue;
                if ((request.getId() != null && request.getId().equals(track.getId()))
                        || (request.getName() != null && request.getName().equals(track.getName()))) {
                    it.remove();
                    picks.replace(houseId, list);
                    return true;
                }
            }
            return false;
        }
    }

    public boolean topPickMusic(Music request, String houseId) {
        synchronized (locks.forHouse(houseId)) {
            List<Music> list = getPickListNoPlaying(houseId);
            Music track = find(list, request.getId());
            if (track == null) {
                for (Music candidate : list) {
                    if (candidate.getName() != null && candidate.getName().equals(request.getId())) {
                        track = candidate;
                        break;
                    }
                }
            }
            if (track == null) return false;
            list.remove(track);
            track.setTopTime(System.currentTimeMillis());
            list.add(track);
            picks.replace(houseId, list);
            return true;
        }
    }

    public boolean clearPlayList(String houseId) {
        synchronized (locks.forHouse(houseId)) {
            picks.reset(houseId);
            return true;
        }
    }

    private Music find(List<Music> list, String id) {
        for (Music track : list) {
            if (id != null && id.equals(track.getId())) return track;
        }
        return null;
    }

    public boolean isPicked(String id, String houseId) {
        if (find(getPickListNoPlaying(houseId), id) != null) return true;
        Music current = playing.getPlaying(houseId);
        return current != null && id != null && id.equals(current.getId());
    }

    public Object[] getMusicById(String id, String houseId) {
        List<Music> list = getPickListNoPlaying(houseId);
        Music track = find(list, id);
        return track == null ? null : new Object[]{track, list};
    }

    public Long black(String id, String houseId) { return blacklist.add(id, houseId); }
    public Long unblack(String id, String houseId) { return blacklist.remove(id, houseId); }
    public boolean isBlack(String id, String houseId) { return blacklist.isMember(id, houseId); }

    public String showBlackMusic(String houseId) {
        Set<String> ids = blacklist.showBlackList(houseId);
        return ids == null || ids.isEmpty() ? null : String.join(",", ids);
    }
}
