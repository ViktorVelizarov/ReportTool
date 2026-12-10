package com.example.reportservice;

import com.example.reportservice.ai.AiEndpoints;
import com.example.reportservice.asset.AssetEndpoints;
import com.example.reportservice.auth.Access;
import com.example.reportservice.auth.AccessTokens;
import com.example.reportservice.auth.Authenticator;
import com.example.reportservice.branding.BrandingEndpoints;
import com.example.reportservice.config.AiSettings;
import com.example.reportservice.config.Config;
import com.example.reportservice.datapoint.DatapointEndpoints;
import com.example.reportservice.export.ChromiumPdfRenderer;
import com.example.reportservice.export.PdfEndpoints;
import com.example.reportservice.export.PdfRenderer;
import com.example.reportservice.json.Json;
import com.example.reportservice.model.ModelEndpoints;
import com.example.reportservice.openremote.HttpClients;
import com.example.reportservice.openremote.ManagerClient;
import com.example.reportservice.openremote.ServiceRegistration;
import com.example.reportservice.report.ReportEndpoints;
import com.example.reportservice.web.BasePath;
import com.example.reportservice.web.Router;
import com.example.reportservice.web.StaticHandler;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OpenRemote external service: serves the report web interface, live OpenRemote data, the saved
 * reports and the PDFs of reports, has a model write the text of a report when one is set up, and
 * keeps a lease on the manager registry. See README.md for the settings.
 */
public final class ReportService {

  private static final Logger LOG = LoggerFactory.getLogger(ReportService.class);
  private static final String SERVICE_ID = "report-service";
  private static final Duration HEARTBEAT = Duration.ofSeconds(20);

  private ReportService() {}

  public static void main(String[] args) throws IOException {
    Config config;
    try {
      config = Config.load();
    } catch (IllegalArgumentException e) {
      LOG.error("Invalid configuration: {}", e.getMessage());
      System.exit(1);
      return;
    }

    ManagerClient manager = new ManagerClient(config);
    HttpServer server =
        startServer(
            config.port(),
            config.basePath(),
            config.frameAncestors(),
            manager,
            config.reportsDir(),
            config.insecureTls(),
            authenticator(config),
            config.ai());
    ServiceRegistration registration =
        new ServiceRegistration(
            manager, describeService(config), config.globalService(), HEARTBEAT);
    registration.start();

    Runtime.getRuntime()
        .addShutdownHook(
            new Thread(
                () -> {
                  registration.stop();
                  server.stop(0);
                }));
    LOG.info("Saved reports are kept in {}", config.reportsDir().toAbsolutePath());
    if (config.ai() == null) {
      LOG.info("AI text is not set up (AI_BASE_URL and AI_MODEL)");
    } else {
      LOG.info("AI text is set up: the model {} at {}", config.ai().model(), config.ai().host());
    }
    LOG.info(
        "Listening on port {}; the manager opens the web interface at {}/",
        config.port(),
        config.serviceUrl());
  }

  /**
   * How a request is let in: with the access token of a user who is logged in to OpenRemote,
   * checked against the keys of Keycloak, or, with REQUIRE_LOGIN=false, without a login at all.
   */
  private static Authenticator authenticator(Config config) {
    if (config.requireLogin()) {
      return new AccessTokens(
          config.keycloakUrl(), config.realm(), HttpClients.create(config.insecureTls()));
    }
    LOG.warn(
        "REQUIRE_LOGIN=false: anyone who can reach the service reads every realm that the service user may. "
            + "For local development only, NEVER in production");
    return Authenticator.withoutLogin(config.realm());
  }

  /**
   * What the service tells the manager about itself. Its address is {@code SERVICE_URL}; that of a
   * global service ends in {@code {realm}}, which the manager replaces with the realm that is open
   * in its UI: with the realm name for a super user ({@code /manufacturer}) and with {@code
   * ?realm=manufacturer} for other users.
   */
  static ObjectNode describeService(Config config) throws IOException {
    String homepage = config.serviceUrl() + (config.globalService() ? "/{realm}" : "/");
    return Json.object()
        .put("serviceId", SERVICE_ID)
        .put("label", "Report Studio")
        .put("icon", "file-chart")
        .put("version", BuildInfo.version())
        .put("homepageUrl", homepage)
        .put("status", "AVAILABLE");
  }

  /**
   * Starts the server for the data endpoints, the saved reports, the PDF export, the AI text, the
   * login of the web interface and, for every other path, the web interface, all of them also under
   * {@code basePath} (see {@link BasePath}), which the pages of {@code frameAncestors} may show in
   * a frame. The endpoints let in the requests that {@code logins} lets in. The reports are kept in
   * {@code reportsDir}, with the PDFs that are kept of them. The PDFs are made by Playwright's
   * Chromium when it is installed. {@code ai} is the model that is set up to write the text of a
   * report, or null when there is none.
   */
  static HttpServer startServer(
      int port,
      String basePath,
      List<String> frameAncestors,
      ManagerClient manager,
      Path reportsDir,
      boolean insecureTls,
      Authenticator logins,
      AiSettings ai)
      throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
    // the browser opens the web interface at this address, which is why the port is known only now
    String address = "http://127.0.0.1:" + server.getAddress().getPort();
    PdfRenderer pdf =
        ChromiumPdfRenderer.isInstalled()
            ? new ChromiumPdfRenderer(address, insecureTls)
            : PdfEndpoints.UNAVAILABLE;
    ReportEndpoints reports;
    try {
      reports =
          new ReportEndpoints(
              reportsDir, Clock.systemUTC(), user -> manager.as(user.realm(), user.token()), pdf);
    } catch (IOException e) {
      server.stop(0); // lets the port go again
      throw e;
    }

    Router router = new Router(new StaticHandler(frameAncestors), logins);
    new AiEndpoints(ai, Clock.systemUTC()).register(router);
    new AssetEndpoints(manager).register(router);
    new BrandingEndpoints(manager).register(router);
    new DatapointEndpoints(manager).register(router);
    new ModelEndpoints(manager).register(router);
    new PdfEndpoints(pdf).register(router);
    reports.register(router);
    // how the web interface logs in, which it asks before it has a login
    router.get("/login", Access.PUBLIC, request -> logins.pageLogin());

    server.setExecutor(
        Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("http-", 1).factory()));
    BasePath.serveUnder(router.register(server), basePath);
    server.start();
    return server;
  }
}
