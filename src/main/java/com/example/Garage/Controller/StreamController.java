package com.example.Garage.Controller;

import com.example.Garage.service.CurrentUserService;
import com.example.Garage.service.LiveUpdateService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Server-Sent Events stream of live updates for the logged-in user (events: ready, booking,
 * notification, location). The SPA reads it with fetch() so the JWT stays in the
 * Authorization header instead of the URL.
 */
@RestController
@RequestMapping("/api/stream")
@RequiredArgsConstructor
public class StreamController {

    private final LiveUpdateService liveUpdateService;
    private final CurrentUserService currentUserService;

    @GetMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("isAuthenticated()")
    public SseEmitter stream() {
        return liveUpdateService.subscribe(currentUserService.getCurrentUserId());
    }
}
