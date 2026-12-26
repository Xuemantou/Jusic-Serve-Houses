package com.scoder.jusic.service.music;

import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.repository.ConfigRepository;
import com.scoder.jusic.repository.MusicVoteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 投票和调度共用同一个按在线人数计算的阈值。 */
@Service
@RequiredArgsConstructor
public class SkipVoteService {
    private final MusicVoteRepository votes;
    private final ConfigRepository config;
    private final JusicProperties properties;

    public Long vote(String sessionId, String houseId) {
        return votes.add(houseId, sessionId);
    }

    public Long getVoteCount(String houseId) {
        Long count = votes.size(houseId);
        return count == null ? 0L : count;
    }

    public boolean passed(String houseId, long count, int online) {
        if (count <= 0 || online <= 0) return false;
        Float rate = config.getVoteRate(houseId);
        if (rate == null || !(rate > 0 && rate <= 1)) rate = properties.getVoteRate();
        return count >= online * rate;
    }

    public void reset(String houseId) {
        votes.reset(houseId);
    }
}
