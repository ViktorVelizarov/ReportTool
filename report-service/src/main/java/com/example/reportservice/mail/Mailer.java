package com.example.reportservice.mail;

import java.io.IOException;

/** Sends emails. */
@FunctionalInterface
public interface Mailer {

  /**
   * @throws IOException if the email could not be sent; the message says why
   */
  void send(Email email) throws IOException;
}
