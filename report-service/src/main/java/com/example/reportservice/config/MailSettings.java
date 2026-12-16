package com.example.reportservice.config;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.util.function.UnaryOperator;

/**
 * The mail server that the reports of the schedules are sent through. The settings are the
 * manager's own ({@code OR_EMAIL_...}, see {@code EmailNotificationHandler} of OpenRemote), so that
 * an installation sets up its mail server once for both.
 *
 * @param host the host of the mail server
 * @param port its port, 587 by default
 * @param user the user to log in with, or null for a server that needs no login, as a mail server
 *     for testing
 * @param password the password of the user, or null without a user
 * @param startTls whether the connection is encrypted with STARTTLS, which is then required, so
 *     that nothing goes out unencrypted
 * @param protocol {@code smtp}, or {@code smtps} for a server that is encrypted from the start, as
 *     on port 465; STARTTLS is always {@code smtp}
 * @param from the address that the emails are sent from, which may have a name, as in {@code Report
 *     Studio <reports@example.com>}
 */
public record MailSettings(
    String host,
    int port,
    String user,
    String password,
    boolean startTls,
    String protocol,
    String from) {

  private static final int DEFAULT_PORT = 587;
  private static final String DEFAULT_FROM = "no-reply@localhost";

  /**
   * The settings of the mail server, or null when email is not set up, which is when there is no
   * {@code OR_EMAIL_HOST}. A setting that is blank counts as one that is not there, as a compose
   * file passes on a setting that is not set as an empty one.
   *
   * @throws IllegalArgumentException if a setting is invalid, or only one of the user and the
   *     password is there
   */
  static MailSettings from(UnaryOperator<String> env) {
    String host = setting(env, "OR_EMAIL_HOST");
    if (host == null) {
      return null;
    }
    String user = setting(env, "OR_EMAIL_USER");
    String password = setting(env, "OR_EMAIL_PASSWORD");
    if ((user == null) != (password == null)) {
      throw new IllegalArgumentException(
          "A login to the mail server needs both OR_EMAIL_USER and OR_EMAIL_PASSWORD: "
              + (user == null ? "OR_EMAIL_USER" : "OR_EMAIL_PASSWORD")
              + " is missing (set it, or remove the other)");
    }
    boolean startTls = startTls(setting(env, "OR_EMAIL_TLS"));
    return new MailSettings(
        host,
        port(setting(env, "OR_EMAIL_PORT")),
        user,
        password,
        startTls,
        startTls ? "smtp" : protocol(setting(env, "OR_EMAIL_PROTOCOL")),
        from(setting(env, "OR_EMAIL_FROM")));
  }

  private static String setting(UnaryOperator<String> env, String name) {
    String value = env.apply(name);
    return value == null || value.isBlank() ? null : value.strip();
  }

  private static int port(String value) {
    if (value == null) {
      return DEFAULT_PORT;
    }
    try {
      int port = Integer.parseInt(value);
      if (port >= 1 && port <= 65535) {
        return port;
      }
    } catch (NumberFormatException e) {
      // reported below, as a number out of range is
    }
    throw new IllegalArgumentException("OR_EMAIL_PORT must be a port number, 1 to 65535");
  }

  /**
   * True by default, as for the manager; a value that is neither true nor false is refused rather
   * than read as false, which would send in the clear.
   */
  private static boolean startTls(String value) {
    if (value == null) {
      return true;
    }
    if (!value.equals("true") && !value.equals("false")) {
      throw new IllegalArgumentException("OR_EMAIL_TLS must be true or false, not " + value);
    }
    return value.equals("true");
  }

  private static String protocol(String value) {
    if (value == null) {
      return "smtp";
    }
    if (!value.equals("smtp") && !value.equals("smtps")) {
      throw new IllegalArgumentException("OR_EMAIL_PROTOCOL must be smtp or smtps, not " + value);
    }
    return value;
  }

  private static String from(String value) {
    String from = value == null ? DEFAULT_FROM : value;
    try {
      new InternetAddress(from, true);
      return from;
    } catch (AddressException e) {
      throw new IllegalArgumentException(
          "OR_EMAIL_FROM must be an email address, such as reports@example.com, not " + from);
    }
  }

  /** Keeps the password out of logs. */
  @Override
  public String toString() {
    return "MailSettings[host="
        + host
        + ", port="
        + port
        + ", user="
        + user
        + ", startTls="
        + startTls
        + ", protocol="
        + protocol
        + ", from="
        + from
        + "]";
  }
}
