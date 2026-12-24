package com.example.Garage.ratelimit;

import com.example.Garage.exception.TooManyRequestsException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Locale;

/**
 * Slows down password guessing, per username. Every attempt uses up one try before the password is
 * checked (so guesses sent in parallel can't slip through together) and a successful login gives all
 * tries back, so in effect only wrong passwords count. Once the tries are used up, even the right
 * password has to wait.
 */
@Service
@RequiredArgsConstructor
public class LoginAttemptService {

    private final RateLimiter limiter;
    private final RateLimitProperties limits;

    /** Call before checking the password. */
    public void beforeAttempt(String username) {
        if (!limits.enabled()) return;
        long wait = limiter.tryAcquire(key(username), limits.loginFailures());
        if (wait > 0) {
            throw new TooManyRequestsException("Too many wrong passwords for this account. Try again in "
                    + RateLimitFilter.friendly(wait) + ".", wait);
        }
    }

    public void onSuccess(String username) {
        limiter.reset(key(username));
    }

    private static String key(String username) {
        return "login:" + username.trim().toLowerCase(Locale.ROOT);
    }
}
