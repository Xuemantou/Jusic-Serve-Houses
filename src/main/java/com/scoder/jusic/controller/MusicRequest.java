package com.scoder.jusic.controller;

import com.scoder.jusic.common.message.Response;
import com.scoder.jusic.model.MessageType;
import com.scoder.jusic.service.SessionService;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;

/** 单条 STOMP 消息的房间与发送者。私信和房间广播使用不同的出口。 */
final class MusicRequest {
    private final SessionService sessions;
    final String sessionId;
    final String houseId;

    MusicRequest(SessionService sessions, StompHeaderAccessor accessor) {
        this.sessions = sessions;
        sessionId = accessor.getSessionId();
        houseId = (String) accessor.getSessionAttributes().get("houseId");
    }

    String role() {
        String role = sessions.getRole(sessionId, houseId);
        return role == null ? "" : role;
    }

    static boolean isAdmin(String role) {
        return "root".equals(role) || "admin".equals(role);
    }

    boolean requireAdmin() {
        if (isAdmin(role())) return true;
        reject("你没有权限");
        return false;
    }

    void reply(MessageType type, Response<?> response) {
        sessions.send(sessionId, type, response, houseId);
    }

    void reject(String message) {
        reply(MessageType.NOTICE, Response.failure((Object) null, message));
    }

    void confirm(String message) {
        reply(MessageType.NOTICE, Response.success((Object) null, message));
    }

    void broadcast(MessageType type, Response<?> response) {
        sessions.send(type, response, houseId);
    }

    void announce(String message) {
        broadcast(MessageType.NOTICE, Response.success((Object) null, message));
    }
}
