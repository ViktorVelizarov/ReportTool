package com.example.reportservice.auth;

/**
 * How the web interface logs its user in, which {@code GET /login} tells it.
 *
 * @param required    whether the calls of the page need a login
 * @param keycloakUrl the address that the users reach Keycloak at, with {@code /auth}; null when no login is required
 * @param clientId    the client of Keycloak that the page logs in with, the manager's own ({@code openremote}) as the
 *                    page of OpenRemote's ml-forecast service does; null when no login is required
 */
public record PageLogin(boolean required, String keycloakUrl, String clientId) {

    /** The page does not log in. */
    public static final PageLogin NONE = new PageLogin(false, null, null);
}
