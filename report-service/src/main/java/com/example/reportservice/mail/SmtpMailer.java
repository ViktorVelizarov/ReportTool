package com.example.reportservice.mail;

import com.example.reportservice.config.MailSettings;
import jakarta.activation.DataHandler;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.Properties;

/**
 * Sends emails through the mail server of the settings, with Angus Mail, the library that the
 * manager sends its emails with. Each email has a connection of its own: there are few of them, and
 * a connection that is kept between them could be dropped by the server.
 */
public final class SmtpMailer implements Mailer {

  /** How long connecting to the mail server may take. */
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(20);

  /** How long the mail server may take to answer, and to take a part of an email. */
  private static final Duration TIMEOUT = Duration.ofSeconds(60);

  private static final String UTF_8 = StandardCharsets.UTF_8.name();

  private final MailSettings settings;
  private final Session session;

  public SmtpMailer(MailSettings settings) {
    this.settings = settings;
    this.session = Session.getInstance(properties(settings));
  }

  /**
   * The settings as properties of Angus Mail: without time limits a mail server that does not
   * answer would hold up the reports of the schedules for good, and with STARTTLS the server must
   * encrypt the connection before anything is sent, also a password.
   */
  static Properties properties(MailSettings settings) {
    String prefix = "mail." + settings.protocol() + ".";
    Properties properties = new Properties();
    properties.setProperty(prefix + "host", settings.host());
    properties.setProperty(prefix + "port", Integer.toString(settings.port()));
    properties.setProperty(prefix + "connectiontimeout", Long.toString(CONNECT_TIMEOUT.toMillis()));
    properties.setProperty(prefix + "timeout", Long.toString(TIMEOUT.toMillis()));
    properties.setProperty(prefix + "writetimeout", Long.toString(TIMEOUT.toMillis()));
    properties.setProperty(prefix + "ssl.checkserveridentity", "true");
    if (settings.startTls()) {
      properties.setProperty(prefix + "starttls.enable", "true");
      properties.setProperty(prefix + "starttls.required", "true");
    }
    if (settings.user() != null) {
      properties.setProperty(prefix + "auth", "true");
    }
    return properties;
  }

  @Override
  public void send(Email email) throws IOException {
    try {
      MimeMessage message = message(email);
      try (Transport transport = session.getTransport(settings.protocol())) {
        transport.connect(settings.user(), settings.password());
        transport.sendMessage(message, message.getAllRecipients());
      }
    } catch (MessagingException e) {
      throw new IOException("The email could not be sent: " + reason(e), e);
    }
  }

  private MimeMessage message(Email email) throws MessagingException {
    MimeMessage message = new MimeMessage(session);
    message.setFrom(new InternetAddress(settings.from(), true));
    for (String address : email.to()) {
      message.addRecipient(Message.RecipientType.TO, new InternetAddress(address, true));
    }
    message.setSubject(email.subject(), UTF_8);
    message.setSentDate(new Date());

    MimeMultipart parts = new MimeMultipart();
    MimeBodyPart text = new MimeBodyPart();
    text.setText(email.text(), UTF_8);
    parts.addBodyPart(text);
    for (Email.Attachment attachment : email.attachments()) {
      MimeBodyPart file = new MimeBodyPart();
      file.setDataHandler(
          new DataHandler(new ByteArrayDataSource(attachment.content(), attachment.type())));
      file.setFileName(attachment.name());
      file.setDisposition(Part.ATTACHMENT);
      parts.addBodyPart(file);
    }
    message.setContent(parts);
    message.saveChanges();
    return message;
  }

  /**
   * What went wrong, on one line: Angus Mail puts what caused an error on lines of their own in its
   * message, such as the answer of the server or why it could not be reached.
   */
  private static String reason(MessagingException e) {
    return e.getMessage() == null ? e.toString() : e.getMessage().replaceAll("\\s+", " ").strip();
  }
}
