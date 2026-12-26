package com.scoder.jusic;

import com.scoder.jusic.configuration.HouseContainer;
import com.scoder.jusic.configuration.JusicEnvironment;
import com.scoder.jusic.configuration.JusicProperties;
import com.scoder.jusic.model.House;
import com.scoder.jusic.repository.*;
import com.scoder.jusic.repository.impl.HousesRepositoryImpl;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.*;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class HouseLifecycleTest {
    private final HousesRespository houses = mock(HousesRespository.class);
    private final MusicDefaultRepository playlists = mock(MusicDefaultRepository.class);
    private final ConfigRepository configs = mock(ConfigRepository.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final HouseContainer container = new HouseContainer(configs, sessions, playlists,
            mock(MusicPlayingRepository.class), mock(MusicPickRepository.class), mock(MusicVoteRepository.class),
            mock(MusicBlackRepository.class), mock(SessionBlackRepository.class), new JusicProperties(),
            houses, mock(RetainKeyRepository.class));

    private House house(String id, Boolean permanent) {
        House house = new House();
        house.setId(id);
        house.setEnableStatus(permanent);
        return house;
    }

    @Test
    @SuppressWarnings("unchecked")
    void scanRecognizesOnlyThisInstancesRoomConfigurations() throws Exception {
        HousesRepositoryImpl repository = new HousesRepositoryImpl();
        RedisTemplate redis = mock(RedisTemplate.class);
        RedisConnection connection = mock(RedisConnection.class);
        Cursor<byte[]> cursor = mock(Cursor.class);
        ReflectionTestUtils.setField(repository, "redisTemplate", redis);
        ReflectionTestUtils.setField(repository, "redisKeys",
                new JusicProperties.RedisKeys(new JusicEnvironment(new MockEnvironment())));
        when(redis.execute(any(RedisCallback.class))).thenAnswer(invocation ->
                ((RedisCallback<?>) invocation.getArgument(0)).doInRedis(connection));
        when(connection.scan(any(ScanOptions.class))).thenReturn(cursor);
        Iterator<String> keys = Arrays.asList("jusic_config_8080_room_a", "jusic_config_8080_",
                "jusic_config_8888_other", "jusic_default_src_8080__room_a_wy:456",
                "jusic_default_src_8080__room_a_qq:789", "other_data").iterator();
        when(cursor.hasNext()).thenAnswer(call -> keys.hasNext());
        when(cursor.next()).thenAnswer(call -> keys.next().getBytes(StandardCharsets.UTF_8));

        assertEquals(Collections.singleton("room_a"), repository.configuredHouseIds());
        verify(connection).scan(argThat(options -> "jusic_config_8080_*".equals(options.getPattern())));
        verify(cursor).close();
    }

    @Test
    void restartPreservesPermanentPlaylistsAndClearsOnlyOrphanRooms() {
        List<House> saved = Arrays.asList(house("DEFAULT", true), house("room_a", true));
        when(houses.initialize()).thenReturn(saved);
        when(houses.configuredHouseIds()).thenReturn(new HashSet<>(Arrays.asList("DEFAULT", "room_a", "gone")));

        assertEquals(saved, container.clearSurvive());
        verify(sessions).destroy("room_a");
        verify(configs).destroy("gone");
        verify(playlists).destroy("");
        verify(playlists).destroyAll("gone");
        verifyNoMoreInteractions(configs, playlists);
    }

    @Test
    void shutdownCleansMultipleTemporaryRoomsAndPersistsSurvivorsInOrder() {
        House lobby = house("DEFAULT", null);
        House permanent = house("room_a", true);
        container.setHouses(new CopyOnWriteArrayList<>(Arrays.asList(
                lobby, house("temp1", false), permanent, house("temp2", null))));

        container.destroy();
        verify(playlists).destroy("");
        verify(playlists).destroyAll("temp1");
        verify(playlists).destroyAll("temp2");
        verifyNoMoreInteractions(playlists);
        verify(sessions).destroy("room_a");
        verify(houses).destroy(Arrays.asList(lobby, permanent));
        assertEquals(Arrays.asList(lobby, permanent), container.getHouses());
    }
}
