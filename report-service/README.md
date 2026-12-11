# report-service

An external service for [OpenRemote](https://openremote.io). It serves the Report Studio web interface (the
[frontend](../frontend) folder) and registers itself in the manager's external service registry so the interface can
be shown inside the manager UI. It also exposes live OpenRemote data (assets, attributes and their stored history) and
the asset model as read-only JSON, makes the PDF of a report (see [PDF export](#pdf-export)), keeps the reports that
authors save (see [Saved reports](#saved-reports)) and the PDFs that they export of them (see
[Finished reports](#finished-reports)), and has a language model write the text of a report, when one is set up (see
[AI text](#ai-text)).

On startup it registers as `report-service`, then sends a heartbeat every 20 seconds (the manager drops a service
after 60 seconds without one). If the manager forgets it (for example after a restart) it registers again, and it
deregisters on shutdown. It serves the realm of its service user or, registered as a global service, every realm (see
[Serving every realm](#serving-every-realm)). Only users who are logged in to OpenRemote can call it (see
[Login](#login)).

## Requirements

- JDK 21 (the Gradle wrapper downloads Gradle itself)
- A running OpenRemote manager and Keycloak
- A **service user** in the realm you want to register in. Create one in the manager UI (Users, Service users).
  Its client ID and secret are the credentials below. It needs the role `write:services`, which registering asks for,
  and with `REQUIRE_LOGIN=false` also `read:assets` (see [Login](#login)). To serve every realm it has to be a super
  user, see below.
- For the PDF export: Playwright's Chromium, installed once with `./gradlew installBrowser`, see
  [PDF export](#pdf-export).
  The rest of the service works without it.

## Configuration

Settings are read from environment variables and from a `.env` file in the working directory. Environment variables
take precedence. Copy [.env.example](.env.example) to `.env` (git-ignored) to get started.

| Setting              | Default                      | Description                                                                                                                    |
| -------------------- | ---------------------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| `OR_CLIENT_ID`       | required                     | Service user client ID                                                                                                         |
| `OR_CLIENT_SECRET`   | required                     | Service user client secret                                                                                                     |
| `OR_REALM`           | `master`                     | Realm the service user belongs to                                                                                              |
| `OR_GLOBAL_SERVICE`  | `false`                      | Register as a global service shown in every realm, see [Serving every realm](#serving-every-realm)                             |
| `OR_MANAGER`         | `http://127.0.0.1:8080`      | Manager base URL                                                                                                               |
| `OR_KEYCLOAK`        | `http://127.0.0.1:8081/auth` | Keycloak base URL including `/auth`                                                                                            |
| `PORT`               | `5000`                       | Port this service listens on                                                                                                   |
| `SERVICE_URL`        | `http://localhost:{PORT}`    | The address that the manager opens the interface at, see [Web interface](#web-interface)                                       |
| `FRAME_ANCESTORS`    | the address of `OR_MANAGER`  | The addresses of the manager, separated by spaces, that may show the interface in a frame, see [Web interface](#web-interface) |
| `REPORTS_DIR`        | `data/reports`               | The folder that the saved reports are kept in, see [Saved reports](#saved-reports)                                             |
| `OR_INSECURE_TLS`    | `false`                      | Skip TLS certificate verification, also in the browser of the PDF export. **Local testing only.**                              |
| `REQUIRE_LOGIN`      | `true`                       | `false` lets every call in without a login, see [Login](#login). **Local development only.**                                   |
| `AI_BASE_URL`        | none                         | Address of the API of the model that writes the text, see [AI text](#ai-text)                                                  |
| `AI_MODEL`           | none                         | The name of that model, as the API knows it                                                                                    |
| `AI_API_KEY`         | none                         | The key of the API. A local one needs none                                                                                     |
| `AI_TIMEOUT_SECONDS` | `30`                         | How long the service waits for the model, in whole seconds                                                                     |

Keycloak writes an address of its own into every token, the issuer. The manager only accepts tokens whose issuer
matches the `authServerUrl` it advertises at `/api/master/info`, and this service checks the tokens of its users
against the issuer that Keycloak names when the service asks it (see [Login](#login)). In OpenRemote's Docker stack
Keycloak has a fixed address (`KC_HOSTNAME`, `https://{OR_HOSTNAME}/auth`), so its tokens have that issuer however
Keycloak is reached, also at `http://keycloak:8080/auth` inside the stack. A Keycloak without a fixed address writes
the address that it was called at: then use the same host name for `OR_KEYCLOAK` that the manager and Keycloak are
configured with (for example `localhost` when Keycloak runs behind the docker proxy at `https://localhost/auth`,
`127.0.0.1` otherwise).

## Serving every realm

Without `OR_GLOBAL_SERVICE` the service serves the realm of its service user, and the manager shows it on the Services
page of that realm only. With `OR_GLOBAL_SERVICE=true` it registers once as a **global service**: the manager shows it
on the Services page of every realm, and the data endpoints can read the realm that is open in the manager.

1. In the manager, open the `master` realm and create a service user (Users, Service users) with the realm role
   `admin`, which makes it a super user, and the role `write:services`, which registering needs; with
   `REQUIRE_LOGIN=false` it reads the data itself and needs `read:assets` as well.
2. Put its credentials in `.env` with `OR_REALM=master` and `OR_GLOBAL_SERVICE=true`, and start the service.
3. Select a realm in the manager and open Services, Report Studio.

How it works: the service registers the address `{SERVICE_URL}/{realm}`, and the manager replaces `{realm}` with the
realm that is open. A super user gets the name of the realm (`http://localhost:5000/manufacturer`), any other user a
query parameter (`http://localhost:5000/?realm=smartcity`), so the interface is served at both. The data
endpoints take the realm as the query parameter `realm` (see below). Only a super user may read a realm other than its
own, so the service user of a realm-scoped service cannot be used for this. The interface reads the realm from its
address and sends it with every call.

The manager checks a token against the realm in the URL of a call, so a token of `master` is only good for
`/api/master/...`, also for a super user. The service therefore always calls the API of its own realm and names the
realm to read in the request, which is what the manager's own UI does for a super user: in the asset query. The data
point API only knows asset IDs, so the service first asks whether the realm has the asset.

A realm that is named like an endpoint (`assets`, `branding`, `login` or `reports`) cannot be opened as `/{realm}`,
which is the endpoint; use `/?realm=assets`.

## Login

Only users who are logged in to OpenRemote can use the service, as OpenRemote's
[guide for external services](https://docs.openremote.io/docs/developer-guide/external-services) asks and as its
ml-forecast service does it. Every call to the endpoints below needs the access token that Keycloak gives a user who
logs in to the manager, as `Authorization: Bearer <token>`; only the files of the web interface and the logo of a realm
(`/branding/logo`) are open to anyone. The service checks the token itself (`AccessTokens`): it has to be signed with
RS256 by a key of the realm that it is from, have the issuer that Keycloak names for that realm, be an access token
(not an ID or refresh token), be made for the manager's client `openremote` and not have expired, with ten seconds of
leeway for clocks that differ. The client is the one in `azp`, or in the audience, and a service user may name its own,
as the manager itself checks it (`TokenVerifierImpl` of OpenRemote): a token that another application of the realm got
from Keycloak is refused. The issuer and the keys of a realm are read from Keycloak (`OR_KEYCLOAK`) when the first token
of the realm comes in, and the keys are kept for five minutes.

| Answer                                 | When                                                                                                                                             |
| -------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------ |
| `401`, with `WWW-Authenticate: Bearer` | The call has no token, or one that is not valid or has expired. Nothing is read, saved, deleted or sent to the model of the [AI text](#ai-text). |
| `403`                                  | The user lacks the role of the endpoint, or asks for a realm that they may not use, or OpenRemote does not let them read what they ask.          |

What a user may do follows the manager's rules, and the roles work as those of Insights do, as OpenRemote asked:

- **Roles.** Reading (the data, the asset model, the branding, the saved and finished reports and the PDF export)
  needs the role `read:services`, which the manager asks as well to show its Services page. Saving and removing
  reports, keeping their PDFs and having the [AI text](#ai-text) written, needs `write:services`, as changing a dashboard of Insights needs `write:insights`,
  and the web interface of a user without it only shows the reports (see the
  [frontend README](../frontend/README.md#saved-reports)). Both are roles of the
  manager (of its client `openremote`); a user gets them in the manager with their roles, and the composite roles Read
  and Write of the manager include them. The data needs the manager's own role `read:assets` as well, which the manager
  checks itself (see below); Read includes it.
- **Realms.** A user may use the realm they are logged in to, and a super user (a user of the master realm with the
  realm role `admin`) every realm, as in the manager. A call that names no realm is about the realm of the user.
- **The data of OpenRemote is read as the user.** The service reads the assets and their history from the manager with
  the access token of the user who asks, in the realm they are logged in to (`ManagerClient.as`), so the manager gives
  it exactly what it gives that user in its own UI. A restricted user (a user with the realm role `restricted_user`)
  gets only the assets that are linked to them, with only the attributes that are marked to be read by restricted
  users; an asset or attribute that the manager refuses them is not found (`404`), as it is not there for them. The
  service user only registers the service and reads what the manager gives everyone: the asset model, the manager's
  configuration for the branding, and the logo.

The web interface logs in before it calls anything, as the page of ml-forecast does: with Keycloak's own adapter and
the manager's client `openremote`, in the realm that its address names (see the
[frontend README](../frontend/README.md#run)). It asks the service how, at `GET /login`, which anyone may call:

| Endpoint     | Description                                                                                                                                                                                                                                                                                                                                 |
| ------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `GET /login` | `{"required": true, "keycloakUrl": "https://localhost/auth", "clientId": "openremote"}`: the address that the users reach Keycloak at, which is that of the issuer of the tokens of the service user's realm, and the client to log in with. With `REQUIRE_LOGIN=false` it is `{"required": false, "keycloakUrl": null, "clientId": null}`. |

`REQUIRE_LOGIN=false` turns the login off: every call is let in without a token, the web interface does not log in,
and the service reads every realm that its service user may, which is what it did before it had a login. That is for
running the service on a development machine only, outside OpenRemote's proxy, where the web interface could not log
in anyway: Keycloak sends a user back after the login only to an address on the manager's own host. The service warns
about it in its log when it starts.

## Run

```
./gradlew run --console=plain
```

Or build a start script with `./gradlew installDist` and run `build/install/report-service/bin/report-service`.
The web interface is served at `http://localhost:5000/`. Stop with Ctrl-C to deregister cleanly. Logs go to the
console; the format and level are in `src/main/resources/logback.xml`.

The web interface can only log in behind OpenRemote's proxy (see [Run in Docker](#run-in-docker)), as Keycloak sends a
user back after the login only to the manager's own host. To use it at `http://localhost:5000/`, start the service with
`REQUIRE_LOGIN=false`, for development only (see [Login](#login)).

## Run in Docker

The [docker](../docker) folder runs Report Studio the way OpenRemote's
[guide for external services](https://docs.openremote.io/docs/developer-guide/external-services) runs a service: in a
container of its own in the Docker Compose stack of the manager, behind the stack's proxy, at
`https://{host}/services/report-studio`, so on the manager's host name and protocol.

- `docker/Dockerfile` builds the image: the service with the interface in it, and Playwright's Chromium with the system
  libraries it needs. Only the files that `docker/Dockerfile.dockerignore` names go into the build, so the image holds
  no secret. From the root of the repository: `docker build -f docker/Dockerfile -t report-studio .`
- `docker/docker-compose.yml` is OpenRemote's stack (`docker-compose.yml` of openremote/core) with Report Studio added:
  the service `report-studio`, the volume `report-studio-data` for the saved reports, and the proxy with
  `docker/haproxy.cfg`, which is OpenRemote's proxy configuration with a route that sends `/services/report-studio` to
  the container.

To run it:

1. Create the service user as in [Serving every realm](#serving-every-realm), and copy `docker/.env.example` to
   `docker/.env` (git-ignored) with its client ID and secret. For the [AI text](#ai-text), add its `AI_` settings
   there too.
2. From the root of the repository: `docker compose -p openremote -f docker/docker-compose.yml up -d --build`. The
   project name `openremote` is that of a stack started with OpenRemote's own file, whose volumes, with their data,
   this then uses; its containers are replaced.
3. Open the manager at `https://localhost`, log in, choose a realm and open Services, Report Studio. The page uses the
   login of the manager, so it opens without asking for one.

In the stack the service reaches the manager and Keycloak by their names in it (`http://manager:8080`,
`http://keycloak:8080/auth`) and registers `SERVICE_URL=https://{OR_HOSTNAME}/services/report-studio`, with the
`OR_HOSTNAME` of the stack (`localhost` unless it is set). The saved reports are in the volume, at
`/app/data/reports`; those of a service that ran on its own are moved there with
`docker cp data/reports/. openremote-report-studio-1:/app/data/reports/` and then
`docker exec -u root openremote-report-studio-1 chown -R report-studio:report-studio /app/data`.

Report Studio is for the users of the manager, with their own login and roles (see [Login](#login)). The manager shows
it on the Services page to users with the role `read:services`, which its composite role Read includes, and saving
reports needs `write:services`, which Write includes. A user can also open it at its own address, such as
`https://localhost/services/report-studio/?realm=smartcity`, and then logs in to that realm first. The service reads
the keys that the tokens are signed with from Keycloak inside the stack; the issuer of the tokens is Keycloak's public
address (see [Configuration](#configuration)).

To add a released version of Report Studio to another OpenRemote stack, without building it, follow the
[installation guide](../docker/README.md).

The image is about 1.3 GB: Chromium and its libraries 0.8 GB, Java 0.3 GB and the libraries of the service 0.24 GB,
nearly all of it Playwright's driver. A change of the code only builds a new layer of 1.5 MB. The service runs as the
user `report-studio`, the image has a health check that asks for the interface, and the compose file starts the
container with `init: true`, which ends the processes of the browsers that make the PDFs. The log is
`docker logs openremote-report-studio-1`.

## Web interface

The interface is the [frontend](../frontend) folder, a static site. The build copies it into the `static` folder of the
service's resources (see `processResources` in `build.gradle`) and `StaticHandler` serves it from there, so the
service is still a single jar with nothing else to deploy. A change in `../frontend` needs a new build; `./gradlew run`
does that. The interface is a prototype that reads the assets, attributes, data points and asset model of a realm
through the endpoints below, has its PDFs made by this service, its reports saved by it and the text of a report
written through it, while its CSV and PNG exports and schedules are still mock; the
[frontend README](../frontend/README.md) says what is real and what is mock.

The widgets of the interface are the dashboard builder of OpenRemote's Insights, ported to plain JavaScript, and its
form controls and theme are OpenRemote's own components, bundled. That code is licensed under the AGPL-3.0-or-later,
and the jar includes it, so the jar can only be distributed under that license too. The
[frontend README](../frontend/README.md#license) explains this.

The manager shows the interface inside its Services page by loading the `homepageUrl` the service registers:
`{SERVICE_URL}/`, or `{SERVICE_URL}/{realm}` for a global service (see [Serving every realm](#serving-every-realm)).
`SERVICE_URL` is `http://localhost:{PORT}` unless it is set, which suits local development (Chrome shows an
`http://localhost` page inside an `https://localhost` manager). Anywhere else the interface has to be on the manager's
host name and protocol, or browsers block it as mixed content, which is why OpenRemote's proxy serves it under a path of
its own (see [Run in Docker](#run-in-docker)). The path of `SERVICE_URL`, such as `/services/report-studio`, is then the
path that the service is served under: a request under it is handled as if the path were not there, a request without
it as it is (`BasePath`), and the interface makes its calls under the path that it was opened at.

Only the manager may show the interface in a frame, as OpenRemote's guide for external services recommends: the files
are served with `Content-Security-Policy: frame-ancestors 'self'` and the addresses of `FRAME_ANCESTORS`, which by
default is the address of `OR_MANAGER`. Another website then cannot show the page of a user who is logged in inside its
own, to make them click on it. Behind OpenRemote's proxy the manager has the service's own address (`'self'`); a
manager at another address, which `OR_MANAGER` does not name, has to be set in `FRAME_ANCESTORS`, such as
`https://manager.example.com`. The service sends no `X-Frame-Options`, which cannot allow another address.

## Live OpenRemote data

The service reads live data from the manager's REST API and exposes it as read-only JSON, to users with the role
`read:services` (see [Login](#login)). It reads the assets and their history as the user who asks, who needs the
manager's role `read:assets` for them, and the asset model as its service user. All these endpoints are `GET`.

Every endpoint except the asset model takes the optional query parameter `realm`, the realm to read (letters, digits,
`-` and `_`), for example `http://localhost:5000/assets?realm=smartcity&limit=3`. Without it the realm of the user is
read, and a user who is not a super user can read no other realm (`403`). An asset, or the history of an attribute, is
only found in the realm that has the asset: for another realm the answer is a `404`. With `REQUIRE_LOGIN=false` the
service reads as its service user, which then needs `read:assets` and, for a realm other than its own, has to be a
super user; for any other service user the manager refuses.

One thing the service does guard against: a page of another website that has the browser of a visitor send a request to
the service. Every `POST` and `PUT` must be sent as `application/json` (`415` otherwise). A browser only sends that to
another site after it has asked the service, which does not allow it.

### Assets and attributes

| Endpoint       | Description                                                                                                                                                                                                                                                                                              |
| -------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `/assets`      | Assets, oldest first. Query parameters (all optional): `type` (asset type name, subtypes included), `attributes` (comma separated attribute names, or `*` for all; default: none), `limit` (default: all), `offset`. Returns `{"total": <matching assets, ignoring limit and offset>, "assets": [...]}`. |
| `/assets/{id}` | One asset with all its attributes.                                                                                                                                                                                                                                                                       |

An asset is `{id, name, type, realm, parentId, path, createdOn, version, accessPublicRead, attributes}`, where
`attributes` is left out when they were not requested. An attribute is `{name, type, value, timestamp, meta}`: its
value type, current value, when the value was set (Unix milliseconds) and its meta items (e.g. `units`,
`storeDataPoints`).

### Data points (history)

OpenRemote only stores history for attributes that have the `storeDataPoints` meta item (or an agent link). For other
attributes these endpoints return no data points.

| Endpoint                                             | Description                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            |
| ---------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `/assets/{id}/attributes/{name}/datapoints/period`   | When the stored history begins and ends: `{assetId, attributeName, oldestTimestamp, latestTimestamp}`; both timestamps are `null` if there is none.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    |
| `/assets/{id}/attributes/{name}/datapoints/interval` | The data points of a time range made into one point per interval, oldest first, as `[{timestamp, value}]`, by the manager's own interval query. The point is at the start of its interval and has the value that the formula makes of the data points in it. The manager lines the intervals up on the clock of its own time zone: a day starts at its midnight, a week on its Monday and a month on its first. Query parameters: `from` (required) and `to` (default: now) as for the data points, `interval` (required) an amount and a unit such as `1 hour`, `30 minutes`, `1 day`, `1 week` or `1 month`, `formula` (required) one of `MIN`, `AVG`, `MAX`, `DIFFERENCE` (the change since the previous interval), `COUNT`, `SUM`, `MODE` and `MEDIAN`, and `gapFill` (`true` or `false`, the default): with it an interval without data points is a point with the value `null` (`MODE` leaves it out). A flag counts as 1 and 0; the attribute must be a number or a flag, a flag has no `DIFFERENCE`, and a manager that refuses gives a `400`. |
| `/assets/{id}/attributes/{name}/datapoints`          | Every stored data point in a time range, newest first, as `[{timestamp, value}]`. Query parameters: `from` (required) and `to` (default: now), both included, as epoch milliseconds or an ISO-8601 timestamp with offset, e.g. `2026-01-01T00:00:00Z` (encode a `+` in an offset as `%2B`).                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            |

One query returns at most 100000 data points (a manager setting); use a shorter range if you get a `413`.

Example, the data points of one day:

```
http://localhost:5000/assets/7A6p4AnLTkKxJUCQAAABAA/attributes/temperature/datapoints?from=2026-01-01T00:00:00Z&to=2026-01-02T00:00:00Z
```

### Asset model

| Endpoint            | Description                                                                                                                                                                                                                                                                                                                         |
| ------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `/model/assetInfos` | The asset types of the manager, agents included, with their attributes: `[{assetDescriptor, attributeDescriptors}]`. It is the manager's own `assetInfos` without the lists of meta items and value types that it repeats for every type. The model is the same in every realm and needs no role, so there is no `realm` parameter. |

An `assetDescriptor` is `{descriptorType, name, icon, colour}`: `asset` or `agent`, the type name that the `type` of an
asset refers to, the name of a Material Design Icon and a hex colour without the `#`. `icon` and `colour` are left out
when the type has none. An `attributeDescriptor` is `{name, type, units}`, an attribute that the assets of the type
have, with the name of its value type and the units of its value, which are left out when it has none. Units are in
parts, as OpenRemote names them: `["litre", "per", "hour"]`. The `units` meta item of an asset's own attribute, if it
has one, takes precedence over the descriptor's.

### Branding

| Endpoint         | Description                                                                                                    |
| ---------------- | -------------------------------------------------------------------------------------------------------------- |
| `/branding`      | How the manager shows the realm: `{primaryColour, logo}`. The report uses them to look like the realm.         |
| `/branding/logo` | The image of the logo of the realm, when the logo is a file of the manager; `404` if the realm has none there. |

The manager keeps the look of each realm in its configuration (`manager_config.json`, which an administrator edits on
the manager's Configuration page): under `realms.{realm}` the `styles` that set the colours of the realm, and its
`logo`. A setting that the realm leaves out is that of the `default` entry, as the manager merges them. The service
reads the configuration, which the manager gives to everyone, and passes on two settings:

- `primaryColour` is the `--or-app-color4` of the `styles`, the colour the manager uses for the realm, as `#rgb` or
  `#rrggbb`. A colour in another notation (`red`, `rgb(...)`) is ignored.
- `logo` is the address of the logo, which the browser loads. For a path on the manager
  (`/api/master/configuration/manager/image/smartcity/logo.svg`) it is `branding/logo?realm={realm}`, relative to the
  page: `/branding/logo` gets the image from the manager, without a token, since the manager gives it to everyone, and
  passes it on when it is an image (anything else is a `502`). The browser could not always load it from the manager
  itself: in a Docker stack `OR_MANAGER` is an address inside the stack. An `http://` or `https://` address is passed as
  it is, and anything else is ignored.

Each is left out of the answer when the realm has none, and the answer is `{}` for a manager that has no configuration
(the manager then answers 204, as the one of `docker compose` does until someone saves a configuration). The page keeps
the look of OpenRemote then. An unknown realm has no entry of its own and gets that of `default`.

### Errors

Errors are `{"error": "..."}`. `400` is an invalid parameter or body, `401` a call without a valid login and `403` one
that the user may not make, or that the manager refuses them (see [Login](#login)), `404` an unknown path, asset,
attribute, saved report or finished report, `405` a method that the path does not take (`Allow` says which), `409` a name that another
saved report has, `413` a data point query that returns too much, or a body that is too large, and `415` a body that is
not sent as `application/json`. `502` means OpenRemote failed or refused the service (for example the service user
lacks a role, or Keycloak cannot be reached to check a login) or, for a PDF, that it could not be made; `503` that the
request was interrupted, or that a PDF cannot be made now (see below), and `500` a bug in this service, or a saved
report that cannot be read or written. The AI text has failures of its own, see [AI text](#ai-text).

## PDF export

| Endpoint           | Description                                                                                                                                                                            |
| ------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `POST /export/pdf` | The PDF of the report in the body: A4 landscape, looking as the report does in Preview, with no widget or block of text cut by a page break. The answer is the PDF, `application/pdf`. |

The body is a JSON object that the web interface posts when the author clicks Export PDF (`pdfRequest` in
`js/model/exports.js` of the [frontend](../frontend)): `realm` (the realm that the report is about; without it the realm
of the user), `width` (the width in pixels that the report has in Preview, a whole number from 524 to 4000,
which is the width that the PDF is laid out in; 1280 when it is left out, and `400` when it is not a whole number in
that range), `name`, `periodId`, `asOf` (the moment the report is made for, in milliseconds), `template` (the layout and
widgets, a `DashboardTemplate` of OpenRemote's Insights) and `text` (the generated text that the author approved, as
`{block id: text}`). The service reads only the realm and the width; the page that is printed checks the rest and
refuses what is not a report. The PDF of a saved report is made in the same way when it is kept with the report (see
[Finished reports](#finished-reports)).

**How it works.** For every PDF the service starts a headless browser with a profile of its own, opens `/render.html` of
this service in it, in a window as wide as the report is in Preview, and has it print the page when it is drawn. That
page is the report as in Preview, without the toolbar and the sidebar; it reads the assets and data points from this
service, as the interface does, so the PDF shows what the author saw. The service drives the browser with Playwright
for Java (`ChromiumPdfRenderer`): it gives the page the report, the width and the access token of the user who asked
for the PDF, and waits until the page says that it is drawn. The page sends the token with its calls to this service,
as the interface does, so it reads only what the user may read; an image of the report on another server is loaded as
an image, which gets no token. The interface asks for a PDF with a token that is valid for at least 70 seconds, longer
than a PDF may take. The [frontend README](../frontend/README.md#the-pdf-export) describes the page. The browser ends
when the PDF is made, and its profile is removed. A PDF of a report with a few widgets takes about two seconds on a
development machine, longer for a report with much data.

**Which browser.** Playwright's own Chromium, in the new headless mode (Playwright's `chromium` channel). Install it
once on a machine with `./gradlew installBrowser`, which runs Playwright's CLI with `install --no-shell chromium` and
puts the browser in Playwright's folder for browsers (`%USERPROFILE%\AppData\Local\ms-playwright` on Windows;
`PLAYWRIGHT_BROWSERS_PATH` moves it). A Docker image runs the same CLI with `install --with-deps --no-shell chromium`,
which also installs the system libraries that the browser needs. The service never downloads a browser itself: when
Chromium is not installed, the service starts all the same, says so in its log, and the endpoint answers `503`.
Playwright is not thread safe, so every PDF has a Playwright of its own; each starts Playwright's driver, a Node.js
program that comes with it in the `driver-bundle` jar (218 MB, with Node.js for every platform), next to the browser.
Playwright starts Chromium without its sandbox, which is its default. It was tried with Playwright 1.65.1 (Chrome for
Testing 159) on Windows 11 and in the Docker image (Ubuntu 24.04, see [Run in Docker](#run-in-docker)).

**Limits.** A body can be 2 MB at most (`413`). At most two browsers run at a time and a request waits up to a minute
for its turn (`503`). A PDF that is not ready within a minute is a `502`, and so is a page that cannot draw the report;
the answer then has its message. The endpoint needs the role `read:services`, as the data endpoints do, and the browser
opens whatever the report refers to, such as the address of an image, from the machine of the service. With
`OR_INSECURE_TLS=true` the browser accepts any TLS certificate, so that an image can be on a server with a self-signed
one.

## Saved reports

The service keeps the reports that authors save, so that a report can be opened again later and made with the data of
that day. A saved report is the setup of a report, not what it shows: nothing of the data or of the generated text is in
it.

| Endpoint               | Description                                                                                                                                                                                                                                    |
| ---------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `GET /reports`         | The saved reports of the realm by name, ignoring case: `[{id, name, updatedAt}]`.                                                                                                                                                              |
| `POST /reports`        | Saves the report in the body as a new saved report. The answer is its `{id, name, updatedAt}`.                                                                                                                                                 |
| `GET /reports/{id}`    | The saved report: `{id, name, periodId, template, instructions, schedule, createdAt, updatedAt}`.                                                                                                                                              |
| `PUT /reports/{id}`    | Saves the report in the body over the saved report with the ID, under the name that the body gives it. Answers like `POST`; an ID that the realm does not have is a `404`.                                                                     |
| `DELETE /reports/{id}` | Removes the saved report with the ID, so that it is no longer listed and cannot be opened, and its name is free again. The answer is `204` and has no body; an ID that the realm does not have, also one that was removed already, is a `404`. |

All of them take the optional query parameter `realm`, as the data endpoints do, and keep the reports of each realm
apart. Reading needs the role `read:services`, saving and removing `write:services` (see [Login](#login)). The body of
`POST` and `PUT` is what the web interface saves of a report (`reportOf` in `js/state.js` of the
[frontend](../frontend)):

| Property       | Description                                                                                                                                                                  |
| -------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `name`         | 1 to 80 characters without control characters; the spaces around it are dropped. Required.                                                                                   |
| `periodId`     | The time frame of the report, such as `last30`. It is relative, so a report that is opened a month later is made for the days before that day; it is never a date. Required. |
| `template`     | The layout and widgets, a `DashboardTemplate` of OpenRemote's Insights: an object with a list `widgets`, which can be empty. Required.                                       |
| `instructions` | What the author told the AI about the report, an object. Optional.                                                                                                           |
| `schedule`     | When the report is made by itself, an object, or `null`. Optional.                                                                                                           |

The service checks that these are there and of the right kind, and keeps them as they are, so a new setting of the web
interface needs no change here. Other properties are ignored: the service gives the report its `id` (a UUID) and the
times `createdAt` and `updatedAt` (Unix milliseconds). The web interface checks what it reads when it opens a report.

**Names.** A report is its ID and not its name: saving a report with `PUT` under another name renames it. A name is
unique within a realm, upper and lower case ignored, because the author tells the reports apart by their name; a name
that another report has is a `409`, for `POST` and for `PUT` alike.

**Who sees a report.** The saved reports of a realm are shared by everyone who may use the realm, as OpenRemote asked,
but a report is only there for a user who may read all the data that it shows (`ReportData`): the attributes in the
`attributeRefs` of its widgets, and each of the `attributeNames` of each of the `assetIds` of a table of chosen assets.
A table of all the assets of a type shows only what its reader may read, so it does not count. The service asks the
manager which of them the user may read, as the user, in one query for all the reports of a list, so the manager's
own rules decide: a restricted user, for example, sees only the reports of the attributes that restricted users may
read of the assets that are linked to them. A report that is not there for the user is not in their list, and opening
it, saving over it or removing it is a `404`, as for a report that does not exist. A user may only save a report whose
data they may read (`403` otherwise). A super user may read every asset there is, so every report is there for them,
also one with an asset that was deleted since, which they can then mend or remove. A report without data, such as one
with only an image, is there for everyone.

**Where they are kept.** In `REPORTS_DIR`, which is relative to the folder that the service is started from (so
`report-service/data/reports` for `./gradlew run`) and is made at startup; the service does not start when it cannot.
Each report is the file `{realm}/{id}.json`, written to a file of its own first and then moved into place, so that a
report is never half written. The folder can be copied to make a backup. `DELETE` removes the file of a report, also
one that cannot be read, and logs it; deleting the file by hand does the same. A damaged file is skipped, and logged, so
that it cannot hide the other reports. Keep the folder on a volume if the service runs in a container, or the reports go
with the container.

**Limits.** There is one service at a time: the files are guarded by a lock in the process, so two services on one
folder could overwrite each other. A report can be 2 MB at most (`413`). A report has no author: anyone who sees it
and has the role `write:services` can change or remove it for all the others, and when two people save the same report
the last save wins. A failure to read or write a file is a `500`, with the cause in the log.

## Finished reports

The service keeps the PDF of a saved report each time that an author exports it, as a finished report of that report,
so that it can be downloaded again later as it was made. The web interface lists them for the saved report that is open
(see the [frontend README](../frontend/README.md#saved-reports)).

| Endpoint                                  | Description                                                                                                                                                                       |
| ----------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `GET /reports/{id}/finished`              | The finished reports of the saved report, newest first: `[{id, name, periodId, asOf, createdAt, createdBy}]`.                                                                     |
| `POST /reports/{id}/finished`             | Makes the PDF of the report in the body, as `POST /export/pdf` does, and keeps it as a finished report of the saved report with the ID. The answer is the PDF, `application/pdf`. |
| `GET /reports/{id}/finished/{finishedId}` | The PDF of the finished report, `application/pdf`; one that the saved report does not have is a `404`.                                                                            |

All of them take the optional query parameter `realm`, as the saved reports do, which is also the realm of the PDF (the
`realm` of the body is not used), and answer a saved report that is not there for the user with a `404`. Reading needs
the role `read:services` and keeping a PDF `write:services`, so the PDF that a user who may only read exports is
downloaded but not kept. The body of `POST` is that of `POST /export/pdf`: the report as it is on the page, also when
it has changes that are not saved. Besides the width, the service checks what it keeps of it:

| Property   | Description                                                                                                                          |
| ---------- | ------------------------------------------------------------------------------------------------------------------------------------ |
| `name`     | Up to 80 characters without control characters; the spaces around it are dropped, and it may be empty, as the field of the name may. |
| `periodId` | The time frame of the report, as for a saved report. Required.                                                                       |
| `asOf`     | The moment that the report is made for, a whole number of Unix milliseconds above 0. Required.                                       |
| `template` | The layout and widgets, as for a saved report. Required.                                                                             |

A finished report is what the web interface needs to name the PDF and to say which days it is about: the `name`,
`periodId` and `asOf` of the request, and when the PDF was made (`createdAt`, Unix milliseconds) and by whom
(`createdBy`, the user name of the login). The text of the AI is not kept apart: it is in the PDF.

**Who sees a finished report.** A PDF shows what its maker could read to everyone who opens it, where a report on the
page reads its data as whoever looks at it. So a finished report is only there for a user who sees its saved report and
may read all the data in the PDF (`ReportData.shownInPdf`): the data that counts for a saved report, the assets of a
table of chosen assets also when it shows none of their attributes (their names are in it), and the assets of a table of
all the assets of a type that its maker could read. The service asks the manager for the last as the maker, when it
keeps the PDF, and keeps all of it with the PDF; which of it a user may read it asks in one query for all the finished
reports of a list. A finished report that is not there for the user is not in their list, and downloading it is a
`404`. A user may only keep a PDF whose data they may read (`403` otherwise). A super user sees them all.

**Where they are kept.** Next to the file of their saved report, in a folder named after its ID: each is its PDF,
`{realm}/{id}/{finishedId}.pdf`, and what it is, `{realm}/{id}/{finishedId}.json`. The PDF is written first and the JSON
file last, each in one step, so a finished report is only listed once all of its PDF is there, and a file that is not a
finished report is skipped and logged. They are kept until their saved report is removed: `DELETE /reports/{id}`
removes them with it, and logs what it cannot remove. A PDF that was being made while its saved report was removed is
not kept (`404`).

## AI text

The text of a report (an introduction, the findings, a description of each widget and a conclusion) is written by a
language model. The service has no model of its own and no vendor's library: it is set up with the address of an API
that is compatible with OpenAI's chat completions, which hosted models and local ones (Ollama, for example) both offer,
so who runs the model is a setting and not code.

| Setting              | Example                                                     | Description                                                                                             |
| -------------------- | ----------------------------------------------------------- | ------------------------------------------------------------------------------------------------------- |
| `AI_BASE_URL`        | `https://api.anthropic.com/v1`, `http://localhost:11434/v1` | The address of the API, `http` or `https`, without a query. The service adds `/chat/completions` to it. |
| `AI_MODEL`           | `claude-haiku-5-5`, `llama3.2`                              | The name of the model as that API knows it.                                                             |
| `AI_API_KEY`         |                                                             | The key of a hosted API, which is sent as `Authorization: Bearer`. A local API needs none.              |
| `AI_TIMEOUT_SECONDS` | `30`                                                        | How long the service waits for the model, a whole number of seconds from 1.                             |

AI text is set up when `AI_BASE_URL` and `AI_MODEL` are both there. With neither it is switched off, which is the
default, and the rest of the service works as before. With only one of the two the service does not start and says
which one is missing, and so it does for an address or a time limit that is not valid. A setting that is empty counts
as one that is not there. The key is in `.env` or the environment only: the service does not log it, and no endpoint
gives it.

| Endpoint         | Description                                                                                                                                                                                                                                                                                                                                                       |
| ---------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `GET /ai/status` | The web interface reads this when it starts: it offers generated text only when a model is set up, and tells the author which model the figures go to. Whether AI text is set up: `{"available": false}`, or `{"available": true, "model", "host", "timeoutSeconds"}` with the name of the model, the host of the API (not its whole address) and the time limit. |
| `POST /ai/text`  | The text that the model writes for the prompt in the body: `{"introduction", "findings", "descriptions", "conclusion"}`, where `descriptions` is a list with a text for each widget, in the order of the widgets.                                                                                                                                                 |

The paths have two parts on purpose: a realm that is called `ai` can still be opened as `/ai`. Both need a login with
the role `write:services`, as OpenRemote asked: having the text written is part of making a report (see
[Login](#login)). Without a login, or without the role, nothing is sent to the model, and the web interface of such a
user does not even ask for the status.

**The prompt.** The body of `POST /ai/text` is a JSON object with `system` (the rules for the model), `user` (the
report, its figures and what to write) and `descriptions` (how many widget descriptions the answer must have, a whole
number from 0 to 100). The web interface makes the prompt (`js/model/prompt.js` of the [frontend](../frontend)), from
figures that it computes itself: the model words them and does not calculate. The service does not read or change the
prompt. It adds the key, makes the call and checks the answer.

**What is sent to the model.** One call, `POST {AI_BASE_URL}/chat/completions`, with the model, the two parts of the
prompt as a `system` and a `user` message, and the shape of the answer as a strict JSON schema (`response_format` of
the type `json_schema`). Nothing else: no sampling settings, no token limit and no streaming, which is the smallest
request that hosted and local APIs alike accept. Nothing of the manager is sent that is not in the prompt.

**The answer.** The service gives the text only when the model finished its answer (`finish_reason` is `stop`) and the
answer is a JSON object with exactly the four kinds of text, none of them empty, and as many descriptions as were asked
for. A schema cannot fix the length of a list, and not every model keeps to a schema, so the service checks this for
every answer. It does not check what the text says: whether every number in it is a figure of the report is for the web
interface to check, which knows the figures.

**Failures.** Each is `{"error": "..."}` with a message that the web interface can show to the author.

| Status | When                                                                                                                                                                |
| ------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `400`  | The body has no `system`, no `user` or no valid `descriptions`.                                                                                                     |
| `413`  | `system` and `user` are more than 60,000 characters together (some 15,000 tokens).                                                                                  |
| `415`  | The body is not sent as `application/json`.                                                                                                                         |
| `429`  | Two calls to the model are running, or ten have started in the last minute.                                                                                         |
| `502`  | The API cannot be reached, refuses the request (the key, the name of the model, a limit of its own) or gives an answer that cannot be used; the message says which. |
| `503`  | AI text is not set up.                                                                                                                                              |
| `504`  | The model did not answer within `AI_TIMEOUT_SECONDS`. The time limit is for the whole call.                                                                         |

**Limits.** The two limits of `429` are for the whole service, which does not know who calls it. They, the size limit
and the rule that a body must be JSON keep a stranger from spending much with the key; they do not replace
authentication (see the note above). A call is not tried again: the author decides.

**The log** gets a line for every call: the model, how long it took and how many tokens went in and out, or why it
failed. For a request that the API refuses, that is what the API says about it, cut to 200 characters. The log never
gets the prompt, the text or the key: what the API says when it refuses the key is left out, because it can repeat a
part of the key (OpenAI's does).

**Which APIs.** The request was made to fit Anthropic's OpenAI-compatible API and Ollama's, by their documentation.
Anthropic's accepts only this kind of `response_format` and refuses sampling settings on its current models, and
Anthropic describes that API as one to test and compare models with, not one for production; its own Messages API
would need a second client next to `ChatClient`. An Ollama server has a small context by default (4,096 tokens with
less than 24 GiB of graphics memory), which a large report does not fit in: start it with `OLLAMA_CONTEXT_LENGTH` set
higher. The service was tried with neither yet, only with a fake model.

## Test

```
./gradlew test
```

The tests of the web interface itself are in the frontend folder (`npm test`). The tests of the PDF export that drive a
real browser, among them one that makes the PDF of a report with the real web interface, are skipped on a machine where
Playwright's Chromium is not installed (`./gradlew installBrowser`).

## Layout

The code is in `src/main/java/com/example/reportservice`, one package per concern:

- `ReportService` - entry point: wiring, the HTTP server and the shutdown hook. `BuildInfo` reads the project version
  that Gradle writes into `build-info.properties`, so the version is defined only in `build.gradle`.
- `config` - `Config`: environment and `.env` settings, with those of the model that writes the text in `AiSettings`.
- `json` - `Json`: the shared JSON mapper.
- `web` - the small HTTP layer: `Router`, `Request` and `ApiException` (routing, the login and the role that a route
  asks, parameters, the realm of a request, bodies and error responses), `Binary` (an answer that is not JSON, such as
  a PDF), `NoContent` (an answer without a body, `204`) and `StaticHandler`, which serves the web interface. The router
  handles every request of the server and leaves what is not a route to `StaticHandler`. `BasePath` serves all of it
  under the path of `SERVICE_URL` as well.
- `auth` - who calls: `AccessTokens` checks the access tokens of Keycloak (see [Login](#login)), `User` is the user of
  a call (realm, roles, super user), `Access` what a route asks (nothing, `read:services` or `write:services`),
  `Authenticator` finds the user of a call, and `PageLogin` tells the web interface how to log in (`GET /login`).
- `openremote` - talking to the manager: `ManagerClient` (Keycloak service user login, token caching, REST calls in
  the realm of the service user, or with `as` in the realm and with the token of a user, both a `ManagerApi`),
  `ServiceRegistration` (registers, heartbeats and deregisters in
  `/api/{realm}/service`, or in `/api/master/service/global` for a global service), `HttpClients` (the HTTP client of
  the calls to the manager and Keycloak) and `Ids` (the rules for asset IDs, names and realm names).
- `ai` - `AiEndpoints` and the `ChatClient` that has the model write the text of a report, with one call to an API
  that is compatible with OpenAI's; `TextAnswer` is the text, and checks that the answer has the right shape, and
  `CallLimits` keeps the calls to two at a time and ten in a minute.
- `asset` - `AssetEndpoints` and the client that reads assets from `/api/{realm}/asset`, with the realm to read in the
  query.
- `branding` - `BrandingEndpoints` and the client that reads the colour and logo of a realm from
  `/api/{realm}/configuration/manager`, and gets the image of a logo that is a file of the manager.
- `datapoint` - `DatapointEndpoints` and the client that reads attribute history, and checks that the realm has the
  asset.
- `model` - `ModelEndpoints` and the client that reads the asset model (asset types and their attributes) from
  `/api/{realm}/model`.
- `export` - `PdfEndpoints` and the `PdfRenderer` that makes the PDF: `ChromiumPdfRenderer` has Playwright start its
  Chromium for every PDF and print the page.
- `report` - `ReportEndpoints` and the `ReportStore` that keeps the saved reports as files, and the
  `FinishedReportStore` that keeps their PDFs; `ReportDraft` is a report as it is sent to be saved, and checks it,
  `PdfRequest` the same for a PDF that is kept, and `ReportData` finds the data that a report or its PDF shows and asks
  the manager which of it a user may read.

A new feature is a new package next to `asset`, `datapoint` and `model`, with an `...Endpoints` class that
`ReportService` registers on the router.

Other resources in `src/main/resources`: `logback.xml`, which sets the log format and level. The web interface is not
in this folder: the build adds it from `../frontend`. The tests mirror the packages, and `support` holds what they
share: the fake manager, a fake Keycloak that signs the access tokens of the tests, the users that the tests log in as
(`Logins`), the fake model, the test server, and `Pdfs`, which reads the pages of a PDF.
