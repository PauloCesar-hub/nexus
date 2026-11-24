package com.nexus.api.notification.application.service;

/** Not the caller's notification, or no such notification: the same 404 either way. */
public class NotificationNotFoundException extends RuntimeException {

    public NotificationNotFoundException() {
        super("Notification not found");
    }
}
