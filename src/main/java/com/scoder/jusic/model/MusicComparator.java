package com.scoder.jusic.model;

import java.util.Comparator;

/** Redis 队尾优先。最近置顶优先，其次按点赞数、较早达到该票数的时间排序。 */
public class MusicComparator implements Comparator<Music> {
    private static final Comparator<Music> ORDER = Comparator
            .comparing(Music::getTopTime, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparingInt(track -> track.getIps() == null ? 0 : track.getIps().size())
            .thenComparing(Music::getGoodTime, Comparator.nullsFirst(Comparator.reverseOrder()))
            .thenComparing(Comparator.comparingLong(Music::getPickTime).reversed());

    @Override
    public int compare(Music first, Music second) {
        return ORDER.compare(first, second);
    }
}
