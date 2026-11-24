package com.nexus.api.identity.application.service;

/**
 * One exception, one message for every bad account token - unknown, expired,
 * already used, wrong purpose, malformed, or its user deactivated (ADR-019).
 * Distinguishing them would tell an attacker which guesses are "warm".
 */
public class InvalidAccountTokenException extends RuntimeException {

    public InvalidAccountTokenException() {
        super("This link is invalid or has expired.");
    }
}
