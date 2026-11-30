package com.example.reportservice.auth;

import java.io.IOException;
import java.util.Set;

/** Finds who makes a request, from its {@code Authorization} header. */
@FunctionalInterface
public interface Authenticator {

    /**
     * @param authorization the {@code Authorization} header of the request, or null when it has none
     * @return the user who makes the request
     * @throws LoginException if the request has no valid login
     * @throws IOException    if the login cannot be checked, because Keycloak cannot be reached
     */
    User authenticate(String authorization) throws LoginException, IOException, InterruptedException;

    /**
     * Lets every request in, as a super user of the realm with every role, without looking for a login: the service
     * then does everything its service user may (REQUIRE_LOGIN=false, for local development only).
     */
    static Authenticator withoutLogin(String realm) {
        User everyone = new User(realm, "anyone", true, Set.of(Access.READ.role(), Access.WRITE.role()));
        return authorization -> everyone;
    }
}
