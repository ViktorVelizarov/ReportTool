# Installing Report Studio in an OpenRemote stack

This guide is for whoever runs an OpenRemote stack with Docker Compose (the `docker-compose.yml` of openremote/core).
It adds a released version of Report Studio to that stack: a fifth container next to the proxy, the manager, Keycloak
and PostgreSQL, behind the stack's proxy at `https://<host>/services/report-studio`, the way OpenRemote's
[guide for external services](https://docs.openremote.io/docs/developer-guide/external-services) adds a service.
Nothing has to be built: every release is a ready Docker image.

```
browser ──https──► proxy ─┬─ /manager, /auth, ... ──► manager, keycloak, postgresql   (unchanged)
                          └─ /services/report-studio ──► report-studio                 (new container)
                                                           ├─ calls manager:8080 and keycloak:8080 in the stack
                                                           └─ keeps templates and saved reports in its volume
```

| What                    | Change                                                                                      |
| ----------------------- | ------------------------------------------------------------------------------------------- |
| The compose file        | One service, `report-studio`, and one volume, `report-studio-data`                          |
| The proxy               | The same image, with a configuration that has one more route (`haproxy.cfg` of this folder) |
| The manager             | One service user, made once in its UI; Report Studio registers itself and shows on Services |
| Keycloak and PostgreSQL | Nothing                                                                                     |

## The releases

Every version is published as the image `ghcr.io/viktorvelizarov/report-studio:<version>`, such as `0.2.0`, which
anyone can pull without logging in. The [releases](https://github.com/ViktorVelizarov/ReportTool/releases) of the
repository list the versions and what each one changed (also in [CHANGELOG.md](../CHANGELOG.md)). Use a version number,
not `latest`, so that the stack only changes when you change the number.

## Install

The commands below run in the folder of the stack's compose file, which has the project name `openremote`.

### 1. Make the service user

Report Studio logs in to the manager as a service user of its own. It serves every realm, so this user has to be a
super user:

1. Log in to the manager as an admin of the `master` realm, open the realm `master`, then Users, Service users, and add
   one, for example `report-studio`.
2. Give it the realm role `admin` (which makes it a super user), the role `write:services` (which registering a
   service needs) and the roles `read:services` and `read:assets` (with which it makes the reports of the schedules).
   Save it, and copy its client ID and secret.

### 2. Put the settings in `.env`

Add these to the `.env` file next to the compose file, which Docker Compose reads. This file holds secrets: keep it out
of version control.

```
REPORT_STUDIO_CLIENT_ID=<the client ID of the service user>
REPORT_STUDIO_CLIENT_SECRET=<its secret>

# Optional: the language model that writes the text of a report. Without the address and the model, AI text is off.
#AI_BASE_URL=https://api.example.com/v1
#AI_MODEL=<the name of the model at that API>
#AI_API_KEY=<the key of a hosted API; a local one needs none>
#AI_TIMEOUT_SECONDS=30

# Optional: the mail server that the reports of the schedules are emailed through. These are the manager's own
# settings: when they are here for the manager already, Report Studio uses the same mail server. Without OR_EMAIL_HOST
# the reports are kept but not emailed.
#OR_EMAIL_HOST=smtp.example.com
#OR_EMAIL_PORT=587
#OR_EMAIL_USER=<the user of the mail server>
#OR_EMAIL_PASSWORD=<its password>
#OR_EMAIL_FROM=Report Studio <reports@example.com>
```

### 3. Add the service and its volume to the compose file

Add this service under `services:`, with the version you install:

```yaml
report-studio:
  image: ghcr.io/viktorvelizarov/report-studio:0.2.0
  restart: always
  init: true # ends the processes of the browsers that make the PDFs
  depends_on:
    manager:
      condition: service_healthy
  environment:
    OR_MANAGER: http://manager:8080
    OR_KEYCLOAK: http://keycloak:8080/auth
    OR_REALM: master
    OR_GLOBAL_SERVICE: "true"
    OR_CLIENT_ID: ${REPORT_STUDIO_CLIENT_ID:?Set REPORT_STUDIO_CLIENT_ID in .env}
    OR_CLIENT_SECRET: ${REPORT_STUDIO_CLIENT_SECRET:?Set REPORT_STUDIO_CLIENT_SECRET in .env}
    SERVICE_URL: https://${OR_HOSTNAME:-localhost}/services/report-studio
    FRAME_ANCESTORS: ${FRAME_ANCESTORS:-}
    AI_BASE_URL: ${AI_BASE_URL:-}
    AI_MODEL: ${AI_MODEL:-}
    AI_API_KEY: ${AI_API_KEY:-}
    AI_TIMEOUT_SECONDS: ${AI_TIMEOUT_SECONDS:-}
    OR_EMAIL_HOST: ${OR_EMAIL_HOST:-}
    OR_EMAIL_PORT: ${OR_EMAIL_PORT:-}
    OR_EMAIL_USER: ${OR_EMAIL_USER:-}
    OR_EMAIL_PASSWORD: ${OR_EMAIL_PASSWORD:-}
    OR_EMAIL_TLS: ${OR_EMAIL_TLS:-}
    OR_EMAIL_PROTOCOL: ${OR_EMAIL_PROTOCOL:-}
    OR_EMAIL_FROM: ${OR_EMAIL_FROM:-}
  volumes:
    - report-studio-data:/app/data
```

And add the volume under `volumes:` at the top of the file:

```yaml
report-studio-data:
```

| Setting                            | What it is                                                                                                                                                                                               |
| ---------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `OR_MANAGER`, `OR_KEYCLOAK`        | Where Report Studio reaches the manager and Keycloak: by their names inside the stack                                                                                                                    |
| `OR_REALM`, `OR_GLOBAL_SERVICE`    | The realm of the service user, and that Report Studio is a global service, shown on the Services page of every realm                                                                                     |
| `OR_CLIENT_ID`, `OR_CLIENT_SECRET` | The service user of step 1, from `.env`                                                                                                                                                                  |
| `SERVICE_URL`                      | The address that Report Studio registers with the manager, and that the email to a report admin links to: the manager's own host, then `/services/report-studio`. `OR_HOSTNAME` is the stack's host name |
| `FRAME_ANCESTORS`                  | Other addresses that may show Report Studio in a frame; empty is right behind the proxy, where the manager is on the same address                                                                        |
| `AI_...`                           | The optional language model of step 2                                                                                                                                                                    |
| `OR_EMAIL_...`                     | The optional mail server of step 2. An empty one takes the default of the manager: port 587, STARTTLS on, from `no-reply@localhost`                                                                      |

Every other setting has a default that fits the stack; all of them are described under Configuration in the
[service's README](../report-service/README.md#configuration).

### 4. Give the proxy the route to Report Studio

The proxy sends `/services/report-studio` to the new container when its configuration has a route for it.
[haproxy.cfg](haproxy.cfg) in this folder is the configuration of the openremote/proxy image with that route added (in
two parts marked "Report Studio"; the first lines of the file say which version of the proxy's configuration it is).
Take the file of the release that you install, for example
`https://raw.githubusercontent.com/ViktorVelizarov/ReportTool/v0.2.0/docker/haproxy.cfg`, put it next to the compose
file, and give it to the proxy service in the compose file:

```yaml
proxy:
  # ... as it is, and add:
  volumes:
    - ./haproxy.cfg:/data/report-studio/haproxy.cfg:ro
  environment:
    HAPROXY_CONFIG: /data/report-studio/haproxy.cfg
```

The proxy keeps its other volumes and settings. When the stack's proxy runs another version, or a configuration of its
own, add the two parts marked "Report Studio" to that configuration instead.

### 5. Start it

```
docker compose -p openremote up -d
```

Docker Compose pulls the image (about 1.3 GB the first time, mostly the browser that makes the PDFs), starts Report
Studio and starts the proxy again with its new configuration. The manager, Keycloak and PostgreSQL keep running.

### 6. Check that it works

1. `docker compose -p openremote ps report-studio` shows it `healthy` within a minute.
2. Its log, `docker compose -p openremote logs report-studio`, says
   `Registered report-service instanceId=... realm=master global=true`, whether AI text and email are set up, and
   `Checking the schedules of the report templates every minute`.
3. In the manager, choose a realm and open Services: Report Studio is in the list. It opens with the login of the
   manager, so it does not ask for one.

Who may use it follows the manager's roles, as for Insights: `read:services` (in the composite role Read) to see the
reports, and `write:services` (in Write) to save and delete them and to have text written by the model.

## Upgrade, and go back

Back up the volume first (see [Back up and restore](#back-up-and-restore)). Change the version in `image:`, look in
the [changelog](../CHANGELOG.md) for new settings and roles of the service user, and run:

```
docker compose -p openremote pull report-studio
docker compose -p openremote up -d report-studio
```

Going back works the same way, with the earlier version. The report templates stay in the volume `report-studio-data`
through both. When a release changes `haproxy.cfg`, its changelog says so.

## Back up and restore

Everything that Report Studio keeps is in its volume, `openremote_report-studio-data`: the report templates, their
saved reports (the PDFs) and the runs of the schedules, with the reports that wait for their AI text to be checked. It
is not in the manager's PostgreSQL database, so a backup of the stack's database does not have it: back up this volume
as well, at least before every upgrade. The settings are not in the volume: keep `.env` and the compose file with the
stack's own files (`.env` has the secret of the service user and the key of the model).

A backup is one compressed file in the folder of the compose file. Report Studio is stopped for the few seconds that it
takes, so that no schedule or save changes the files halfway; a schedule whose time passes meanwhile makes its report
as soon as Report Studio is back.

```
docker compose -p openremote stop report-studio
docker compose -p openremote run --rm --no-deps --user root -v "${PWD}:/backup" --entrypoint tar report-studio czf /backup/report-studio-backup.tar.gz -C /app/data .
docker compose -p openremote start report-studio
```

The commands use the image and the volume of the service in the compose file, so they need nothing else; as `root`
they may write to the folder, and the files keep their owner in the backup. Put the date in the name of the file when
you keep several, and keep a copy off the server.

To restore a backup, put its file in the folder of the compose file as `report-studio-backup.tar.gz` and run the
commands below. They replace everything in the volume with the backup. This also works on a new server, or after the
volume was removed: Docker Compose makes the volume again.

```
docker compose -p openremote stop report-studio
docker compose -p openremote run --rm --no-deps --user root -v "${PWD}:/backup" --entrypoint sh report-studio -c "find /app/data -mindepth 1 -delete && tar xzf /backup/report-studio-backup.tar.gz -C /app/data"
docker compose -p openremote start report-studio
```

What changed after the backup is lost. A schedule whose latest time came after the backup makes the report of that
time again when Report Studio starts, so its recipients (or its report admin) may get it twice.

## Remove it

Take the service `report-studio` out of the compose file, give the proxy back its own configuration (remove the volume
and `HAPROXY_CONFIG` of step 4), and run `docker compose -p openremote up -d --remove-orphans`. The report templates
stay in the volume until `docker volume rm openremote_report-studio-data`: [back it up](#back-up-and-restore) first if
you may want them again. The service user can be deleted in the
manager.

## Building from the source

To build the image yourself instead, for example to try a change: `docker-compose.yml` in this folder is
OpenRemote's stack with Report Studio added that builds the image from the source, see Run in Docker in the
[service's README](../report-service/README.md#run-in-docker). It also has Mailpit, a mail server for testing that
keeps the emails of the scheduled reports in an inbox at `http://localhost:8025` instead of sending them.
