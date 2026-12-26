package com.scoder.jusic;

import com.scoder.jusic.controller.DefaultPlaylistController;
import com.scoder.jusic.controller.MusicController;
import com.scoder.jusic.controller.MusicSearchController;
import com.scoder.jusic.configuration.JusicInitializing;
import com.scoder.jusic.configuration.JusicDisposable;
import com.scoder.jusic.repository.RetainKeyRepository;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.messaging.handler.annotation.SendTo;
import org.springframework.messaging.simp.annotation.support.SimpAnnotationMethodMessageHandler;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class JusicApplicationTests {
    // 映射检查不触发线上房间的启动清理、停机清理和登录态刷新。
    @MockBean private JusicInitializing initializing;
    @MockBean private JusicDisposable disposable;
    @MockBean private RetainKeyRepository credentials;

    @Autowired
    private SimpAnnotationMethodMessageHandler handler;

    @Test
    void musicDestinationsAreRegisteredOnceWithOriginalOrderTopic() {
        Map<String, Class<?>> expected = new TreeMap<>();
        for (String path : Arrays.asList("pick", "good/{musicId}", "volumn/{volumn}", "vote/{voteRate}",
                "skip/vote", "order", "clear", "delete", "top", "black", "unblack", "blackmusic",
                "banswitch/{ban}", "goodmodel/{good}", "musiccirclemodel/{circle}",
                "musiclistmodel/{circle}", "randommodel/{random}", "banchoose/{ban}")) {
            expected.put("/music/" + path, MusicController.class);
        }
        for (String path : Arrays.asList("search", "searchsonglist", "searchuser")) {
            expected.put("/music/" + path, MusicSearchController.class);
        }
        for (String path : Arrays.asList("setDefaultPlaylist", "clearDefaultPlayList", "playlistSize",
                "defaultPlaylistInfo", "syncDefaultPlaylist", "removeDefaultPlaylistSource")) {
            expected.put("/music/" + path, DefaultPlaylistController.class);
        }

        Map<String, Class<?>> registered = new TreeMap<>();
        handler.getHandlerMethods().forEach((mapping, method) -> {
            for (String path : mapping.getDestinationConditions().getPatterns()) {
                if (!path.startsWith("/music/")) continue;
                assertNull(registered.put(path, method.getBeanType()), path);
                if ("/music/order".equals(path)) {
                    assertArrayEquals(new String[]{"/topic/music/order"},
                            method.getMethodAnnotation(SendTo.class).value());
                }
            }
        });
        assertEquals(expected, registered);
    }
}
