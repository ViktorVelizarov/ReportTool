package com.example.reportservice.mail;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.config.MailSettings;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.Part;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Sending emails to a mail server for tests, GreenMail, as to the mail server of an installation.
 */
class SmtpMailerTest {

  @RegisterExtension
  static final GreenMailExtension MAIL_SERVER =
      new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort());

  private static final byte[] PDF = "%PDF-1.7 a report".getBytes(UTF_8);

  private static final Email EMAIL =
      new Email(
          List.of("ops@example.com", "anna@example.com"),
          "Weekly grid report: 7 Dec \u2013 14 Dec 2026",
          "Hello,\n\nattached is the Weekly grid report for 7 Dec \u2013 14 Dec 2026.",
          List.of(
              new Email.Attachment("weekly-grid-report_2026-12-14.pdf", "application/pdf", PDF)));

  /** The mail server for tests, without encryption, with a login or without one. */
  private static MailSettings settings(String user, String password) {
    return new MailSettings(
        "127.0.0.1",
        MAIL_SERVER.getSmtp().getPort(),
        user,
        password,
        false,
        "smtp",
        "Report Studio <reports@example.com>");
  }

  @Test
  void sendsOneEmailToAllTheRecipientsWithTheTextAndThePdf() throws Exception {
    new SmtpMailer(settings(null, null)).send(EMAIL);

    MimeMessage[] received = MAIL_SERVER.getReceivedMessages();
    assertEquals(2, received.length, "a copy for each recipient");
    MimeMessage message = received[0];
    assertEquals(
        List.of(new InternetAddress("ops@example.com"), new InternetAddress("anna@example.com")),
        List.<Address>of(message.getRecipients(Message.RecipientType.TO)),
        "all of them in To");
    assertNull(message.getRecipients(Message.RecipientType.CC));
    assertEquals(new InternetAddress("Report Studio <reports@example.com>"), message.getFrom()[0]);
    assertEquals(EMAIL.subject(), message.getSubject());

    MimeMultipart parts = (MimeMultipart) message.getContent();
    assertEquals(2, parts.getCount());
    assertEquals(EMAIL.text(), ((String) parts.getBodyPart(0).getContent()).replace("\r\n", "\n"));
    assertTrue(parts.getBodyPart(0).isMimeType("text/plain"));
    Part pdf = parts.getBodyPart(1);
    assertEquals(Part.ATTACHMENT, pdf.getDisposition());
    assertEquals("weekly-grid-report_2026-12-14.pdf", pdf.getFileName());
    assertTrue(pdf.isMimeType("application/pdf"), pdf.getContentType());
    assertArrayEquals(PDF, pdf.getInputStream().readAllBytes());
  }

  @Test
  void logsInWithTheUserAndSaysWhyWhenTheServerRefusesTheLogin() throws Exception {
    MAIL_SERVER.setUser("reports@example.com", "reports", "secret");

    new SmtpMailer(settings("reports", "secret")).send(EMAIL);
    assertEquals(2, MAIL_SERVER.getReceivedMessages().length);

    IOException e =
        assertThrows(
            IOException.class, () -> new SmtpMailer(settings("reports", "wrong")).send(EMAIL));
    assertTrue(
        e.getMessage().startsWith("The email could not be sent: 535 "),
        "the answer of the server: " + e.getMessage());
    assertEquals(2, MAIL_SERVER.getReceivedMessages().length, "nothing more");
  }

  @Test
  void sendsNothingWithStartTlsToAServerWhoseCertificateIsNotTrusted() {
    // GreenMail offers STARTTLS with a certificate of its own, which Java does not trust
    MailSettings plain = settings(null, null);
    MailSettings startTls =
        new MailSettings(
            plain.host(), plain.port(), null, null, true, plain.protocol(), plain.from());

    IOException e = assertThrows(IOException.class, () -> new SmtpMailer(startTls).send(EMAIL));
    assertTrue(e.getMessage().contains("TLS"), e.getMessage());
    assertEquals(0, MAIL_SERVER.getReceivedMessages().length);
  }

  @Test
  void saysWhyWhenTheServerCannotBeReached() throws IOException {
    int closed;
    try (ServerSocket socket = new ServerSocket(0)) {
      closed = socket.getLocalPort();
    }
    MailSettings settings =
        new MailSettings("127.0.0.1", closed, null, null, false, "smtp", "reports@example.com");

    IOException e = assertThrows(IOException.class, () -> new SmtpMailer(settings).send(EMAIL));
    assertTrue(e.getMessage().contains("127.0.0.1"), e.getMessage());
    assertFalse(e.getMessage().contains("\n"), "on one line");
  }

  @Test
  void requiresStartTlsWhenItIsOnAndSetsUpSmtpsUnderItsOwnName() {
    Properties startTls =
        SmtpMailer.properties(
            new MailSettings("smtp.example.com", 587, "u", "p", true, "smtp", "a@example.com"));
    assertEquals("true", startTls.getProperty("mail.smtp.starttls.enable"));
    assertEquals("true", startTls.getProperty("mail.smtp.starttls.required"));
    assertEquals("true", startTls.getProperty("mail.smtp.auth"));

    Properties smtps =
        SmtpMailer.properties(
            new MailSettings("smtp.example.com", 465, null, null, false, "smtps", "a@example.com"));
    assertEquals("smtp.example.com", smtps.getProperty("mail.smtps.host"));
    assertEquals("465", smtps.getProperty("mail.smtps.port"));
    assertEquals("20000", smtps.getProperty("mail.smtps.connectiontimeout"));
    assertEquals("60000", smtps.getProperty("mail.smtps.timeout"));
    assertEquals("true", smtps.getProperty("mail.smtps.ssl.checkserveridentity"));
    assertNull(smtps.getProperty("mail.smtps.starttls.enable"));
    assertNull(smtps.getProperty("mail.smtps.auth"), "no login");
    assertNull(smtps.getProperty("mail.smtp.host"));
  }
}
