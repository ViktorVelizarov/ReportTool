package com.example.reportservice.auth;

import java.io.IOException;
import java.util.Set;

/** Finds who makes a request, from its {@code Authorization} header, and tells the web interface how to log in. */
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
     * How the web interface logs in, so that its calls are let in: by default it does not.
     *
     * @throws IOException if Keycloak cannot be reached to say where it is
     */
    default PageLogin pageLogin() throws IOException, InterruptedException {
        return PageLogin.NONE;
    }

    /**
     * Lets every request in, as a super user of the realm with every role and without a token, without looking for a
     * login: the service then reads as its service user and does everything that it may (REQUIRE_LOGIN=false, for local
     * development only).
     */
    static Authenticator withoutLogin(String realm) {
        User everyone = new User(realm, "anyone", true, Set.of(Access.READ.role(), Access.WRITE.role()), null);
        return authorization -> everyone;
    }
}
