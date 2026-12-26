package com.scoder.jusic.service.music;

/** 单实例内串行化同一房间的读改写。固定数量的锁不会随临时房间累积。 */
final class RoomLocks {
    private final Object[] locks = new Object[256];

    RoomLocks() {
        for (int i = 0; i < locks.length; i++) locks[i] = new Object();
    }

    Object forHouse(String id) {
        return locks[Math.floorMod(id.hashCode(), locks.length)];
    }
}
