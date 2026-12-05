# Report Studio

[ Java 21 | JavaScript | Lit | Keycloak | Playwright | Docker | GitHub Actions |

[![CI][ci-badge]][ci-runs] [![Release][release-badge]][releases]

Report Studio is a reporting tool for [OpenRemote](https://openremote.io), the open-source IoT platform. It is an
external program/service that users open inside the OpenRemote Web Manager. Using it, users can create customizable reports by drag-and-dropping tables, charts, and other elements onto a report template and filling them with chosen IoT device data, collected over a chosen time frame (last 30 days, week, year, etc.) Once the report is built, the user can save it, export it as a file, set up automatic re-generation of the report with fresh data on a chosen day, use an AI model implemented into the tool to analyze the report's figures, and more.

<!-- Screenshot: Report Studio on the Services page of the Manager, with a report open in Preview. -->

## Features

- Drag-and-drop report builder. It is the dashboard builder of OpenRemote's Insights page, ported from TypeScript to
  plain JavaScript, and has line chart, bar chart, KPI, gauge, table and image widgets.
- Live data: assets, attributes and their stored history, read from the Manager's REST API. Bar charts are grouped per
  hour, day, week or month by the Manager's own interval query.
- Time frames: last 7, 30 or 90 days, last month or last quarter. A saved report always shows the latest period.
- AI-written text: an introduction, key findings, a description of each widget and a conclusion.
  - The page computes every figure itself: lowest and highest values, trends, level changes, unusual days and a
    comparison with the previous period. The model only puts them into words.
  - Works with any API compatible with OpenAI's chat completions, hosted or local (such as Ollama).
  - Every block of text stays a draft until the author approves, edits or removes it. Only approved text goes into
    the PDF.
- PDF export: the service prints the report in headless Chromium (Playwright for Java) on A4 landscape. The PDF looks
  exactly like the Preview, and no widget is cut by a page break.
- Saved reports, kept per realm as JSON files: unique names, a warning before unsaved changes are lost, and delete
  with a confirmation.
- Login and permissions like the Manager's own:
  - Keycloak login, with single sign-on inside the Manager.
  - The service checks each access token itself: signature, issuer, client and expiry.
  - Data is read with the user's own token, so the Manager's rules apply, also for restricted users.
  - Users without the `write:services` role get a read-only view.
- The report takes the realm's colour and logo from the Manager's configuration.
- Runs as an OpenRemote external service: it registers itself, sends heartbeats and appears on the Services page of
  every realm.
- Docker image that runs in OpenRemote's own stack, behind its HAProxy proxy.
- CI on every pull request (tests, formatting, image build and smoke test). Tagged releases are published to the GitHub
  Container Registry.
- Around 550 automated tests: JUnit 5 for the service, the Node.js test runner for the page.

Not included yet: sending scheduled reports (a schedule can be set and is saved with the report, but nothing is sent)
and the CSV and PNG downloads of a single widget.

## Architecture

![C4 container diagram: the report author opens the Services page of the OpenRemote Manager, which shows the Report Studio page in an iframe. The page logs the user in with Keycloak and calls the Report Studio service, which serves the page, registers with the Manager, reads its data with the user's token, keeps the saved reports as JSON files and asks a language model for the report text.](docs/architecture.png)

## Prerequisites

- Docker Desktop (or Docker Engine with Compose). The compose file in `docker/` starts OpenRemote's whole stack with
  Report Studio in it.
- Git
- For development outside Docker: JDK 21 (the Gradle wrapper downloads Gradle itself) and Node.js 24 for the tests of
  the page and the format check
- Optional: a language model with an OpenAI-compatible API, hosted with an API key or local (Ollama), for the AI text

## Setup

These steps build Report Studio from the source and run it in OpenRemote's stack on your machine. To add a released
version to an existing OpenRemote stack instead, follow the [installation guide](docker/README.md).

1. Clone the repository:

   ```bash
   git clone https://github.com/ViktorVelizarov/ReportTool.git
   cd ReportTool
   ```

2. Create the settings file of the stack. It is git-ignored; the table under
   [Environment Variables](#environment-variables) explains each setting:

   ```bash
   cp docker/.env.example docker/.env
   ```

   (On Windows PowerShell: `Copy-Item docker/.env.example docker/.env`.)

3. Start OpenRemote without Report Studio first, because Report Studio needs a service user that you create in the
   Manager. Docker Compose refuses empty credentials, so give them a temporary value in `docker/.env`
   (`REPORT_STUDIO_CLIENT_ID=later` and `REPORT_STUDIO_CLIENT_SECRET=later`), then start the proxy, which also starts
   the Manager, Keycloak and PostgreSQL:

   ```bash
   docker compose -p openremote -f docker/docker-compose.yml up -d proxy
   ```

4. Create the service user. Open https://localhost and log in as `admin` (the password is `secret` unless
   `OR_ADMIN_PASSWORD` is set). In the realm `master`, go to Users, Service users, and add one, such as
   `report-studio`. Give it the realm role `admin` (Report Studio serves every realm) and the role `write:services`
   (needed to register a service). Copy its client ID and secret into `docker/.env`.

5. Optional: add the `AI_` settings to `docker/.env` to turn on the AI text.

6. Build and start Report Studio:

   ```bash
   docker compose -p openremote -f docker/docker-compose.yml up -d --build
   ```

7. In the Manager, choose a realm and open Services, Report Studio. It uses the Manager's login, so it does not ask for
   one.

## Development

Run the service on your machine against the Manager of the Docker stack. First stop the container, so that only one
Report Studio is registered:

```bash
docker compose -p openremote -f docker/docker-compose.yml stop report-studio
```

In `report-service/.env` (copy it from `.env.example`), set the service user's `OR_CLIENT_ID` and `OR_CLIENT_SECRET`
and these settings, which are for local development only:

```
OR_MANAGER=https://localhost
OR_KEYCLOAK=https://localhost/auth
OR_GLOBAL_SERVICE=true
OR_INSECURE_TLS=true
REQUIRE_LOGIN=false
```

Then install the browser for the PDF export once, and start the service:

```bash
cd report-service
./gradlew installBrowser
./gradlew run --console=plain
```

Open http://localhost:5000. The page has no build step: the service serves `frontend/` as it is, so restart the
service after a change. Outside the proxy the page cannot log in, which is why `REQUIRE_LOGIN=false` turns the login
off.

Tests and the format check, which CI runs on every pull request:

```bash
# the service, from report-service/
./gradlew test

# the page, from frontend/
npm test

# the formatting, from the root of the repository
npm ci
npm run lint
```

[CONTRIBUTING.md](CONTRIBUTING.md) describes the branches, the checks, the code style and how a version is released.

## Environment Variables

The service reads them from the environment or from `report-service/.env`. In the Docker stack, `docker/.env` holds
only the credentials and the AI settings, and the compose file sets the rest. The
[service README](report-service/README.md#configuration) describes every setting.

| Variable                           | Needed             | What it is                                                                                                                       |
| ---------------------------------- | ------------------ | -------------------------------------------------------------------------------------------------------------------------------- |
| `OR_CLIENT_ID`, `OR_CLIENT_SECRET` | yes                | The service user's credentials. In `docker/.env`: `REPORT_STUDIO_CLIENT_ID` and `REPORT_STUDIO_CLIENT_SECRET`.                   |
| `OR_MANAGER`                       | yes                | The Manager's address (default `http://127.0.0.1:8080`; `http://manager:8080` inside the stack).                                 |
| `OR_KEYCLOAK`                      | yes                | Keycloak's address, including `/auth` (default `http://127.0.0.1:8081/auth`).                                                    |
| `OR_REALM`                         | no                 | The service user's realm (default `master`).                                                                                     |
| `OR_GLOBAL_SERVICE`                | no                 | `true` shows Report Studio in every realm. Needs a service user with the realm role `admin`.                                     |
| `SERVICE_URL`                      | no                 | The address the Manager opens the page at. Its path is the path the service is served under (default `http://localhost:{PORT}`). |
| `PORT`                             | no                 | The port the service listens on (default `5000`).                                                                                |
| `REPORTS_DIR`                      | no                 | The folder of the saved reports (default `data/reports`).                                                                        |
| `FRAME_ANCESTORS`                  | no                 | Other Manager addresses that may show the page in a frame (default: the address of `OR_MANAGER`).                                |
| `AI_BASE_URL`, `AI_MODEL`          | for AI text        | The address of an OpenAI-compatible API and the name of the model. Without both, the AI text is off.                             |
| `AI_API_KEY`                       | for a hosted model | The key of the API. A local model needs none.                                                                                    |
| `AI_TIMEOUT_SECONDS`               | no                 | How long the service waits for the model (default `30`).                                                                         |
| `OR_INSECURE_TLS`                  | no                 | `true` accepts self-signed certificates. Local testing only.                                                                     |
| `REQUIRE_LOGIN`                    | no                 | `false` lets every call in without a login. Local development only.                                                              |

## API

Every endpoint except `/login` and `/branding/logo` needs `Authorization: Bearer <access token>` of an OpenRemote user.
`read:services` and `write:services` are client roles of the Manager. Most endpoints take an optional `?realm=`. The
[service README](report-service/README.md#live-openremote-data) has the request and response formats.

| Method   | Endpoint                                             | Role             | Description                                                                              |
| -------- | ---------------------------------------------------- | ---------------- | ---------------------------------------------------------------------------------------- |
| `GET`    | `/login`                                             | none             | Whether the page must log in, and where Keycloak is                                      |
| `GET`    | `/assets`                                            | `read:services`  | Assets of the realm, filtered by type, with chosen attributes                            |
| `GET`    | `/assets/{id}`                                       | `read:services`  | One asset with all its attributes                                                        |
| `GET`    | `/assets/{id}/attributes/{name}/datapoints`          | `read:services`  | Stored history of an attribute in a time range                                           |
| `GET`    | `/assets/{id}/attributes/{name}/datapoints/interval` | `read:services`  | History grouped per interval (such as `1 day`) with a formula (`AVG`, `MIN`, `MAX`, ...) |
| `GET`    | `/assets/{id}/attributes/{name}/datapoints/period`   | `read:services`  | When the stored history begins and ends                                                  |
| `GET`    | `/model/assetInfos`                                  | `read:services`  | Asset types with their attributes, icons and colours                                     |
| `GET`    | `/branding`                                          | `read:services`  | The realm's primary colour and logo                                                      |
| `GET`    | `/branding/logo`                                     | none             | The realm's logo image                                                                   |
| `GET`    | `/reports`                                           | `read:services`  | Saved reports of the realm                                                               |
| `GET`    | `/reports/{id}`                                      | `read:services`  | One saved report                                                                         |
| `POST`   | `/reports`                                           | `write:services` | Save a new report                                                                        |
| `PUT`    | `/reports/{id}`                                      | `write:services` | Save over a report (also renames it)                                                     |
| `DELETE` | `/reports/{id}`                                      | `write:services` | Delete a report                                                                          |
| `POST`   | `/export/pdf`                                        | `read:services`  | The report in the body as a PDF                                                          |
| `GET`    | `/ai/status`                                         | `write:services` | Whether a language model is set up, and which one                                        |
| `POST`   | `/ai/text`                                           | `write:services` | Have the model write the text of a report                                                |

## Project Structure

```
ReportTool/
├── report-service/            # Java 21 service, on the JDK's own HTTP server
│   ├── src/main/java/com/example/reportservice/
│   │   ├── web/               # router, requests, errors, the base path, serving the page
│   │   ├── auth/              # checks Keycloak access tokens; users and roles
│   │   ├── openremote/        # Manager client, service registration and heartbeats
│   │   ├── asset/ datapoint/ model/ branding/
│   │   │                      # read-only endpoints over the Manager's data
│   │   ├── report/            # saved reports as JSON files; who may see which report
│   │   ├── export/            # PDF export with Playwright's Chromium
│   │   ├── ai/                # calls the language model and checks its answer
│   │   └── config/            # settings from the environment and .env
│   ├── src/test/              # JUnit 5, with a fake Manager, Keycloak and model
│   ├── build.gradle           # dependencies, version, Spotless formatting
│   └── .env.example           # every setting the service reads
├── frontend/                  # the page: plain ES modules, no build step
│   ├── js/builder/            # Insights' dashboard builder, ported from TypeScript
│   ├── js/data/               # login, calls to the service, assets, saved reports, AI
│   ├── js/model/              # time frames, statistics, the AI prompt, page breaks of the PDF
│   ├── js/ui/                 # toolbar, paper, review of the generated text, dialogs
│   ├── js/kit/                # stand-ins for OpenRemote's core and model, for its components
│   ├── vendor/                # bundled OpenRemote components, Lit, GridStack, Keycloak adapter
│   └── test/                  # Node.js test runner, with a fake service
├── docker/                    # Dockerfile, compose file (OpenRemote's stack + Report Studio),
│                              # HAProxy config and the installation guide
├── docs/                      # images of this README
├── .github/                   # CI and release workflows, pull request template
├── CHANGELOG.md               # what each version changed
├── CONTRIBUTING.md            # branches, checks, code style and releases
└── README.md
```

## License

No license has been chosen yet. The dashboard builder and the components that are ported or bundled from OpenRemote
are licensed under AGPL-3.0-or-later, so Report Studio can only be distributed under that license as well (see the
[frontend README](frontend/README.md#license)).

[ci-badge]: https://github.com/ViktorVelizarov/ReportTool/actions/workflows/ci.yml/badge.svg?branch=master
[ci-runs]: https://github.com/ViktorVelizarov/ReportTool/actions/workflows/ci.yml
[release-badge]: https://img.shields.io/github/v/release/ViktorVelizarov/ReportTool
[releases]: https://github.com/ViktorVelizarov/ReportTool/releases
