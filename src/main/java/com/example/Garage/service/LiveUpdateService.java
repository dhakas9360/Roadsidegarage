package com.example.Garage.service;

import com.example.Garage.Model.Booking;
import com.example.Garage.Model.Garage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Pushes small "something changed" events to logged-in users over Server-Sent Events, so the
 * UI updates instantly instead of polling. Events carry ids and status only; clients re-fetch
 * the full data through the normal (authorised) REST endpoints.
 *
 * Events are sent after the surrounding transaction commits, so a client that re-fetches on
 * receipt always sees the new state.
 */
@Service
@Slf4j
public class LiveUpdateService {

    /** Long-lived, but finite: clients reconnect automatically, which also refreshes auth. */
    static final long EMITTER_TIMEOUT_MS = 30 * 60 * 1000L;

    private final Map<Long, List<SseEmitter>> emittersByUser = new ConcurrentHashMap<>();

    public SseEmitter subscribe(Long userId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        List<SseEmitter> list = emittersByUser.computeIfAbsent(userId, id -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        Runnable remove = () -> removeEmitter(userId, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        // first event confirms the stream is open (and flushes headers through proxies)
        send(userId, emitter, "ready", Map.of("userId", userId));
        return emitter;
    }

    /** Tell everyone who can see a booking that it changed. For a tow that includes the garage the vehicle goes to. */
    public void bookingChanged(Booking booking) {
        Garage garage = booking.getGarage();
        Set<Long> recipients = new LinkedHashSet<>();
        recipients.add(booking.getUserId());
        if (garage != null) recipients.add(garage.getOwnerUserId());
        if (booking.getAssignedMember() != null) recipients.add(booking.getAssignedMember().getUserId());
        recipients.remove(null);
        recipients.forEach(userId -> sendToUser(userId, "booking", bookingEvent(booking, garage)));

        Garage goingTo = booking.getTow() == null ? null : booking.getTow().getGarage();
        if (goingTo != null && (garage == null || !goingTo.getId().equals(garage.getId()))) {
            sendToUser(goingTo.getOwnerUserId(), "booking", bookingEvent(booking, goingTo));
        }
    }

    private static Map<String, Object> bookingEvent(Booking booking, Garage garage) {
        return Map.of("bookingId", booking.getId(), "status", String.valueOf(booking.getStatus()), "garageId", garage == null ? -1 : garage.getId());
    }

    /** Send an event to every open stream of a user, after the current transaction commits. */
    public void sendToUser(Long userId, String event, Object data) {
        if (userId == null) return;
        afterCommit(() -> {
            List<SseEmitter> list = emittersByUser.get(userId);
            if (list == null) return;
            for (SseEmitter emitter : list) send(userId, emitter, event, data);
        });
    }

    /**
     * Close every open stream of a user (account disabled by an admin). Their browser reconnects,
     * gets a 401 and drops back to the login page.
     */
    public void disconnectUser(Long userId) {
        if (userId == null) return;
        afterCommit(() -> {
            List<SseEmitter> list = emittersByUser.remove(userId);
            if (list == null) return;
            for (SseEmitter emitter : list) {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // already closed
                }
            }
        });
    }

    public int openStreams(Long userId) {
        List<SseEmitter> list = emittersByUser.get(userId);
        return list == null ? 0 : list.size();
    }

    /** Comment-only heartbeat keeps idle connections open through proxies/load balancers. */
    @Scheduled(fixedRate = 20_000)
    public void heartbeat() {
        emittersByUser.forEach((userId, list) -> list.forEach(emitter -> {
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (IOException | IllegalStateException e) {
                removeEmitter(userId, emitter);
            }
        }));
    }

    private void send(Long userId, SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            // client went away; drop the emitter quietly
            removeEmitter(userId, emitter);
        }
    }

    private void removeEmitter(Long userId, SseEmitter emitter) {
        List<SseEmitter> list = emittersByUser.get(userId);
        if (list == null) return;
        list.remove(emitter);
        if (list.isEmpty()) emittersByUser.remove(userId, list);
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
