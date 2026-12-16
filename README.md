# Report Studio

[ Java 21 | JavaScript | Lit | Keycloak | Playwright | Docker | GitHub Actions ]

[![CI][ci-badge]][ci-runs] [![Release][release-badge]][releases]

This is a solo project im doing for the company OpenRemote.

OpenRemote is an open-source platform for managing IoT devices and the data they collect.
Report Studio is an external program/serivce that connects to OpenRemote's web manager platform and lets users turn IoT device
data into structured PDF reports complete with AI analysis.

https://github.com/user-attachments/assets/355d9112-56ac-4833-b7b2-c3aebda81769

## Features

- Drag-and-drop report builder
- Live IoT data from OpenRemote
- Report time frames (last week, last 30 days, last year, and more)
- AI-written report text: introduction, key findings, widget descriptions, and conclusion
- PDF export
- Report templates, with the PDFs exported of each (saved reports)
- Scheduled reports, made with fresh data and emailed as a PDF; with AI text, checked by the report admin first
- Login with OpenRemote's Keycloak
- Docker deployment
- CI/CD pipeline with GitHub Actions, releases on the GitHub Container Registry
- Automated tests

## Architecture

![C4 container diagram: the report author opens the Services page of the OpenRemote Manager, which shows the Report
Studio page in an iframe. The page logs the user in with Keycloak and calls the Report Studio service, which serves the
page, registers with the Manager, reads its data with the user's token, keeps the report templates as JSON files and
asks a language model for the report text.](docs/architecture.png)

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

3. Start OpenRemote without Report Studio first, because Report Studio needs a service user that you create in the
   Manager. Docker Compose refuses empty credentials, so give them a temporary value in `docker/.env`
   (`REPORT_STUDIO_CLIENT_ID=later` and `REPORT_STUDIO_CLIENT_SECRET=later`), then start the proxy, which also starts
   the Manager, Keycloak and PostgreSQL:

   ```bash
   docker compose -p openremote -f docker/docker-compose.yml up -d proxy
   ```

4. Create the service user. Open https://localhost and log in as `admin` (the password is `secret` unless
   `OR_ADMIN_PASSWORD` is set). In the realm `master`, go to Users, Service users, and add one, such as
   `report-studio`. Give it the realm role `admin` (Report Studio serves every realm), the role `write:services`
   (needed to register a service) and the roles `read:services` and `read:assets` (needed to make the reports of the
   schedules). Copy its client ID and secret into `docker/.env`.

5. Build and start Report Studio:

   ```bash
   docker compose -p openremote -f docker/docker-compose.yml up -d --build
   ```

6. In the Manager, choose a realm and open Services, Report Studio. The emails of the scheduled reports go to Mailpit,
   a mail server for testing in the stack, whose inbox is at http://localhost:8025.

## Environment Variables

The service reads them from the environment or from `report-service/.env`. In the Docker stack, `docker/.env` holds
only the credentials and the AI settings, and the compose file sets the rest. The
[service README](report-service/README.md#configuration) describes every setting.

| Variable                           | Needed             | What it is                                                                                                                            |
| ---------------------------------- | ------------------ | ------------------------------------------------------------------------------------------------------------------------------------- |
| `OR_CLIENT_ID`, `OR_CLIENT_SECRET` | yes                | The service user's credentials. In `docker/.env`: `REPORT_STUDIO_CLIENT_ID` and `REPORT_STUDIO_CLIENT_SECRET`.                        |
| `OR_MANAGER`                       | yes                | The Manager's address (default `http://127.0.0.1:8080`; `http://manager:8080` inside the stack).                                      |
| `OR_KEYCLOAK`                      | yes                | Keycloak's address, including `/auth` (default `http://127.0.0.1:8081/auth`).                                                         |
| `OR_REALM`                         | no                 | The service user's realm (default `master`).                                                                                          |
| `OR_GLOBAL_SERVICE`                | no                 | `true` shows Report Studio in every realm. Needs a service user with the realm role `admin`.                                          |
| `SERVICE_URL`                      | no                 | The address the Manager opens the page at. Its path is the path the service is served under (default `http://localhost:{PORT}`).      |
| `MANAGER_PUBLIC_URL`               | no                 | The address people open the Manager at, which the emails to a report admin link to (default `/manager` on the host of `SERVICE_URL`). |
| `PORT`                             | no                 | The port the service listens on (default `5000`).                                                                                     |
| `REPORTS_DIR`                      | no                 | The folder of the report templates, their saved reports and the runs of their schedules (default `data/reports`).                     |
| `FRAME_ANCESTORS`                  | no                 | Other Manager addresses that may show the page in a frame (default: the address of `OR_MANAGER`).                                     |
| `AI_BASE_URL`, `AI_MODEL`          | for AI text        | The address of an OpenAI-compatible API and the name of the model. Without both, the AI text is off.                                  |
| `AI_API_KEY`                       | for a hosted model | The key of the API. A local model needs none.                                                                                         |
| `AI_TIMEOUT_SECONDS`               | no                 | How long the service waits for the model (default `30`).                                                                              |
| `OR_EMAIL_HOST`, `OR_EMAIL_...`    | for email          | The mail server of the scheduled reports, with the Manager's settings. Without the host they are not emailed.                         |
| `OR_INSECURE_TLS`                  | no                 | `true` accepts self-signed certificates. Local testing only.                                                                          |
| `REQUIRE_LOGIN`                    | no                 | `false` lets every call in without a login. Local development only.                                                                   |

## API

Every endpoint except `/login` and `/branding/logo` needs `Authorization: Bearer <access token>` of an OpenRemote user. Most endpoints take an optional `?realm=`. The [service README](report-service/README.md#live-openremote-data) has the request and response formats.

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
| `GET`    | `/reports`                                           | `read:services`  | Report templates of the realm                                                            |
| `GET`    | `/reports/{id}`                                      | `read:services`  | One report template                                                                      |
| `POST`   | `/reports`                                           | `write:services` | Save a new report                                                                        |
| `PUT`    | `/reports/{id}`                                      | `write:services` | Save over a report (also renames it)                                                     |
| `DELETE` | `/reports/{id}`                                      | `write:services` | Delete a report, with its saved reports and the runs of its schedule                     |
| `GET`    | `/reports/{id}/finished`                             | `read:services`  | The PDFs exported or made on schedule of a report template (saved reports), newest first |
| `POST`   | `/reports/{id}/finished`                             | `write:services` | The report in the body as a PDF, which is kept with the report template                  |
| `GET`    | `/reports/{id}/finished/{finishedId}`                | `read:services`  | The PDF of a saved report                                                                |
| `GET`    | `/runs`                                              | `write:services` | The runs of the realm whose AI text waits for approval                                   |
| `GET`    | `/runs/{id}`                                         | `write:services` | A run of a schedule, such as one whose AI text waits to be checked                       |
| `POST`   | `/runs/{id}/send`                                    | `write:services` | Make and email the report of a run that waits, with the AI text that was approved        |
| `POST`   | `/export/pdf`                                        | `read:services`  | The report in the body as a PDF                                                          |
| `GET`    | `/ai/status`                                         | `write:services` | Whether a language model is set up, and which one                                        |
| `POST`   | `/ai/text`                                           | `write:services` | Have the model write the text of the report in the body, from the data the user may read |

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
│   │   ├── report/            # report templates (JSON), their PDFs, schedule runs, reminders; who sees what
│   │   ├── mail/              # sends the emails of the scheduled reports through a mail server
│   │   ├── export/            # PDF export with Playwright's Chromium
│   │   ├── figures/           # reads the figures of a report's widgets that the AI words
│   │   ├── ai/                # makes the prompt, calls the language model and checks its answer
│   │   └── config/            # settings from the environment and .env
│   ├── src/test/              # JUnit 5, with a fake Manager, Keycloak and model, and GreenMail as mail server
│   ├── build.gradle           # dependencies, version, Spotless formatting
│   └── .env.example           # every setting the service reads
├── frontend/                  # the page: plain ES modules, no build step
│   ├── js/builder/            # Insights' dashboard builder, ported from TypeScript
│   ├── js/data/               # login, calls to the service, assets, report templates, AI
│   ├── js/model/              # time frames, schedules, the instructions for the AI, page breaks of the PDF
│   ├── js/ui/                 # toolbar, paper, review of the generated text, dialogs
│   ├── js/kit/                # stand-ins for OpenRemote's core and model, for its components
│   ├── vendor/                # bundled OpenRemote components, Lit, GridStack, Keycloak adapter
│   └── test/                  # Node.js test runner, with a fake service
├── docker/                    # Dockerfile, compose file (OpenRemote's stack + Report Studio and Mailpit),
│                              # HAProxy config and the installation guide
├── docs/                      # images of this README
├── .github/                   # CI and release workflows, pull request template
├── CHANGELOG.md               # what each version changed
├── CONTRIBUTING.md            # branches, checks, code style and releases
└── README.md
```

[ci-badge]: https://github.com/ViktorVelizarov/ReportTool/actions/workflows/ci.yml/badge.svg?branch=master
[ci-runs]: https://github.com/ViktorVelizarov/ReportTool/actions/workflows/ci.yml
[release-badge]: https://img.shields.io/github/v/release/ViktorVelizarov/ReportTool
[releases]: https://github.com/ViktorVelizarov/ReportTool/releases
