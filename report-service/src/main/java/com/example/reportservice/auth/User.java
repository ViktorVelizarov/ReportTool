package com.example.reportservice.auth;

import java.util.Set;

/**
 * Who makes a request: a user who is logged in to a realm of OpenRemote, as their access token says.
 *
 * @param realm     the realm the user is logged in to
 * @param name      the name of the user, for the log
 * @param superUser whether the user is a super user: a user of the master realm with the realm role {@code admin}
 * @param roles     the roles that the user has on the manager (the client {@code openremote}), such as
 *                  {@code read:services}
 * @param token     the access token of the user, with which the service reads from the manager for them; null when no
 *                  login is required, and the service reads as its service user
 */
public record User(String realm, String name, boolean superUser, Set<String> roles, String token) {

    public User {
        roles = Set.copyOf(roles);
    }

    /**
     * Whether the user may use the realm: the realm they are logged in to, or any realm for a super user, as the
     * manager allows it ({@code AuthContext.isRealmAccessibleByUser} of OpenRemote).
     */
    public boolean mayUse(String realm) {
        return superUser || this.realm.equals(realm);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    /** Keeps the token out of logs. */
    @Override
    public String toString() {
        return "User[realm=" + realm + ", name=" + name + ", superUser=" + superUser + ", roles=" + roles + "]";
    }
}
