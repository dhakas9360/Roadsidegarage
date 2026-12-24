package com.example.Garage.exception;

/** The AI helper can't answer (not set up, too slow, over its quota). Answered with 503; the message is shown to the user. */
public class AiUnavailableException extends RuntimeException {
    public AiUnavailableException(String message) {
        super(message);
    }
}
