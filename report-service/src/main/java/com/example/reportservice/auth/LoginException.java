package com.example.reportservice.auth;

/**
 * A request without a valid login: it has no access token, or one that is not valid, such as one that has expired or
 * that the realm did not sign. The router answers it with 401.
 */
@SuppressWarnings("serial")
public final class LoginException extends Exception {

    public LoginException(String message) {
        super(message);
    }

    public LoginException(String message, Throwable cause) {
        super(message, cause);
    }
}
