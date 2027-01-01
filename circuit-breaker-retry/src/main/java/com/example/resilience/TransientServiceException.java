package com.example.resilience;

/** A temporary downstream failure that is safe to retry and counts against the circuit. */
public class TransientServiceException extends RuntimeException {
    public TransientServiceException(String message) {
        super(message);
    }
}
