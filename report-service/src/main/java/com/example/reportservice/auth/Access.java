package com.example.reportservice.auth;

/**
 * What a route asks of the user who calls it: nothing, or a role of the manager. The roles are those that OpenRemote's
 * ml-forecast service asks: {@code read:services} to read and {@code write:services} to change what the service keeps.
 * The manager asks {@code read:services} too, to show its Services page.
 */
public enum Access {

    /** Anyone, also without a login. */
    PUBLIC(null),

    /** A user with the role {@code read:services}. */
    READ("read:services"),

    /** A user with the role {@code write:services}. */
    WRITE("write:services");

    private final String role;

    Access(String role) {
        this.role = role;
    }

    /** The role that the route asks; null for {@link #PUBLIC}. */
    public String role() {
        return role;
    }
}
