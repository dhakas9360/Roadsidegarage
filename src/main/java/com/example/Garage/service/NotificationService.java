package com.example.Garage.service;

import com.example.Garage.Model.Notification;
import com.example.Garage.Repository.NotificationRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepo notificationRepo;
    private final LiveUpdateService liveUpdateService;

    public void notify(Long userId, String message, Long bookingId) {
        if (userId == null) return;

        Notification notification = new Notification();
        notification.setUserId(userId);
        notification.setMessage(message);
        notification.setBookingId(bookingId);
        notification.setCreatedAt(LocalDateTime.now());
        Notification saved = notificationRepo.save(notification);

        // push it live so the bell badge (and the open notifications page) update instantly
        Map<String, Object> payload = new HashMap<>();
        payload.put("id", saved.getId());
        payload.put("message", message);
        payload.put("bookingId", bookingId);
        liveUpdateService.sendToUser(userId, "notification", payload);
    }
}
