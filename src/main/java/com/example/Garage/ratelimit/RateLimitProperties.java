package com.example.Garage.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Request limits (application.properties, app.rate-limit.*). Each rule allows a burst of `capacity`
 * requests and refills evenly over `periodSeconds`, e.g. 10 per 60 s = a burst of 10, then one every 6 s.
 */
@ConfigurationProperties("app.rate-limit")
public record RateLimitProperties(
        @DefaultValue("true") boolean enabled,
        /** wrong passwords per username */
        @DefaultValue Rule loginFailures,
        /** login requests per IP address */
        @DefaultValue Rule loginIp,
        /** new accounts per IP address */
        @DefaultValue Rule register,
        /** AI fault suggestions per user (each one uses up AI provider quota) */
        @DefaultValue Rule ai,
        /** bookings placed per user */
        @DefaultValue Rule booking,
        /** everything under /api per user (or per IP when not signed in) */
        @DefaultValue Rule api) {

    public record Rule(@DefaultValue("60") int capacity, @DefaultValue("60") int periodSeconds) {
        public Rule {
            if (capacity < 1 || periodSeconds < 1) throw new IllegalArgumentException("capacity and periodSeconds must be at least 1");
        }
    }
}
