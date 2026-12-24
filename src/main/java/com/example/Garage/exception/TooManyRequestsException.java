package com.example.Garage.exception;

import lombok.Getter;

/** Answered with 429 Too Many Requests and a Retry-After header. */
@Getter
public class TooManyRequestsException extends RuntimeException {
    private final long retryAfterSeconds;

    public TooManyRequestsException(String message, long retryAfterSeconds) {
        super(message);
        this.retryAfterSeconds = retryAfterSeconds;
    }
}
