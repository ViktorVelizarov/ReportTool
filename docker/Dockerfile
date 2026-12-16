# syntax=docker/dockerfile:1

# Report Studio as a Docker image: the report service with its web interface, and the Chromium that makes the PDFs.
# Build it from the root of the repository (see "Run in Docker" in report-service/README.md):
#
#   docker build -f docker/Dockerfile -t report-studio .
#
# Only the files that Dockerfile.dockerignore lets in are sent to the build, so the .env file with the secrets never is.

# --- Build: the service with the web interface inside it, as ./gradlew installDist makes it ---------------------------
FROM eclipse-temurin:21-jdk-noble AS build

WORKDIR /src/report-service
COPY report-service/gradlew report-service/settings.gradle report-service/build.gradle ./
COPY report-service/gradle gradle
COPY report-service/src/main src/main
COPY frontend /src/frontend

# Gradle and the libraries are kept in a cache of the builder, so that a second build does not download them again.
# The jar of the service goes into a folder of its own: the other libraries only change with a new version of a
# library, so their layer and the layer with Chromium below can come from the cache when only the code changed.
# A checkout on Windows can have gradlew with Windows line endings, which sh cannot run, hence the sed.
RUN --mount=type=cache,target=/root/.gradle \
    sed -i 's/\r$//' gradlew \
 && sh ./gradlew --no-daemon --console=plain installDist \
 && mkdir -p /out/app/lib \
 && mv build/install/report-service/bin /out/app/bin \
 && mv build/install/report-service/lib/report-service-*.jar /out/app/lib/ \
 && mv build/install/report-service/lib /out/libs

# --- Run -------------------------------------------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-noble

LABEL org.opencontainers.image.title="Report Studio" \
      org.opencontainers.image.description="Reports of OpenRemote data, an external service of the OpenRemote Manager" \
      org.opencontainers.image.licenses="AGPL-3.0-or-later"

# Where Playwright keeps its browsers, at build time and when the service runs
ENV PLAYWRIGHT_BROWSERS_PATH=/ms-playwright

WORKDIR /app
COPY --from=build /out/libs/ lib/

# Playwright's own Chromium and the system libraries that it needs, installed with Playwright's CLI from the libraries
# of the service, so that the browser is the version that this Playwright drives. The Node.js that comes with
# Playwright needs libatomic1, which the Java image does not have.
RUN apt-get update \
 && apt-get install -y --no-install-recommends libatomic1 \
 && java -cp "lib/*" com.microsoft.playwright.CLI install --with-deps --no-shell chromium \
 && rm -rf /var/lib/apt/lists/* /tmp/*

COPY --from=build /out/app/ ./

# The service runs as a user of its own. The report templates are kept in /app/data/reports (REPORTS_DIR is relative to
# /app): mount a volume at /app/data, or they go with the container.
RUN useradd --create-home --shell /usr/sbin/nologin report-studio \
 && mkdir -p data/reports \
 && chown -R report-studio:report-studio data
USER report-studio

EXPOSE 5000
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
    CMD curl --fail --silent --output /dev/null "http://localhost:${PORT:-5000}/" || exit 1

CMD ["bin/report-service"]
