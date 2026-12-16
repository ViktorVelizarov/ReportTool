package com.example.reportservice.mail;

import java.util.List;

/**
 * An email in plain text, with files attached.
 *
 * @param to the addresses that it is sent to, all of them in To, as the manager sends an email to a
 *     list of addresses
 * @param subject the subject, on one line
 * @param text the text, which may be empty
 * @param attachments the files that are attached to it
 */
public record Email(List<String> to, String subject, String text, List<Attachment> attachments) {

  /**
   * A file that is attached to an email.
   *
   * @param name the name of the file
   * @param type its media type, such as {@code application/pdf}
   * @param content the file
   */
  public record Attachment(String name, String type, byte[] content) {}
}
