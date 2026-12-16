# Changelog

What changed in each version of Report Studio, newest first. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and the versions follow
[semantic versioning](https://semver.org/spec/v2.0.0.html): 0.x while Report Studio is a prototype. A pull request adds
its lines under "Unreleased"; a release turns that into the section of its version (see CONTRIBUTING.md).

## [Unreleased]

### Added

- A widget can be added without dragging, so that a report can be built with the keyboard too: a click on its card in
  the Widgets tab, or Enter or Space while the card has the focus, puts it at the first free place of the report.
- An installation guide (`docker/README.md`) for adding a released version to an OpenRemote stack: the service user,
  the settings, the compose service, the route in the proxy, how to check it, how to upgrade and go back, and how
  to back up and restore its volume.
- Saved reports: the PDF of a report template is kept with it each time that someone who may change reports exports
  it, and the Saved reports menu in the toolbar lists those of the open report, newest first, to download again.
  A saved report is only there for a user who may read all the data in the PDF, and deleting a report template deletes
  its saved reports, which the question says. New endpoints: `GET` and `POST /reports/{id}/finished` and
  `GET /reports/{id}/finished/{finishedId}`.
- Scheduled reports: the service checks the schedules every minute and makes the report of each time that has passed
  as a PDF, which it keeps under Saved reports, where it is listed as made "by the schedule", and emails it to the
  recipients, with the subject and message of the schedule and the PDF attached. A missed time is made once when the
  service is back, and a paused schedule makes nothing. The service makes them as its service user, which now needs the
  roles `read:services` and `read:assets` as well. A schedule that was saved with version 0.2.0 makes no report until
  it is saved again in the Schedule dialog.
- A scheduled report with AI text is checked before it is sent: at its time the service has the AI write the text from
  the saved answers, and the report waits for approval. A button in the toolbar of Report Studio, with their number,
  lists the reports of the realm that wait for everyone who may change the reports and read their data, and the report
  admin gets an email with a link to Report Studio in the manager, and a reminder each day while it waits. A report
  opens as of its time, with that text; when the AI could not write it then, or the report was saved again since, the AI
  writes it when it is opened. Each block is approved, edited or removed as usual, and Approve and send has the service
  make the report as it is saved, with the approved text, keep it and email it to the recipients. Nothing is sent before
  that. The new endpoints are `GET /runs`, `GET /runs/{id}` and `POST /runs/{id}/send`, for `write:services`, and the
  new setting `MANAGER_PUBLIC_URL` is the address of the manager that the emails link to, by default `/manager` on the
  host of `SERVICE_URL`.
- Email: the mail server is set up with the manager's own settings, `OR_EMAIL_HOST`, `OR_EMAIL_PORT`,
  `OR_EMAIL_USER`, `OR_EMAIL_PASSWORD`, `OR_EMAIL_TLS` and `OR_EMAIL_FROM`, and `OR_EMAIL_PROTOCOL` for a server that
  is encrypted from the start. Without `OR_EMAIL_HOST` the reports are kept but not emailed. The compose file in
  `docker/` adds Mailpit, which keeps the emails in an inbox at `http://localhost:8025` instead of sending them.

### Changed

- The saved reports of version 0.2.0 are called report templates now, so that the PDFs that are kept of them can be
  called saved reports: the menus of the toolbar, the messages, the emails and the documentation say so. The API, the
  code and the files that the service keeps still have the old names.
- AI text: the service reads the figures of the report and makes the prompt, instead of the page. `POST /ai/text`
  takes the report as the page has it open (`name`, `periodId`, `asOf`, `timeZone`, `template` and `instructions`, and
  the query parameter `realm`), reads the data of its widgets with the user's token and answers as before. The page no
  longer writes the prompt to the console of the browser.
- The Schedule dialog sends a report as a PDF only: its choice of files is gone, as the CSV and PNG files made nothing.
  A new switch, Add AI text, says whether the AI writes the text of each report; only then is the report admin asked
  for, who checks that text before the report is sent. The switch can be turned on when a model is set up and the
  questions of Generate text are answered. A schedule is saved with the time zone of the browser and the width of
  Preview, and the service checks it when its report is saved, with a `400` that names what is wrong.
- Schedule can be used once the report is saved as a report template, and says to save it first until then: Save in its
  dialog saved a report that was never saved as well, as "Untitled report" when it had no name.
- Export in the toolbar is one button, Export PDF, instead of a menu: its CSV and PNG entries, which made no file, are
  gone.
- Discard text asks "Discard all generated text?" first, as OpenRemote asks before it discards changes: the text, with
  the author's edits and approvals, cannot be brought back.
- The KPI follows the time frame of the report, as the charts do, unless "Use the report time frame" is switched off
  in its settings; only then does it have its own Timeframe (the last hour, day, week, month or year). A KPI in a report
  template follows the report too, unless it was saved with that switch off.
- The hint of the switch "Add insights beyond the widgets" is one short sentence instead of a list of statistics.
- An error that the report service did not put in words itself, such as the error page of the proxy in front of it,
  says what went wrong instead of giving the status code. When the page cannot start, it also says who to ask if this
  keeps happening.
- The README of the repository describes the whole project: its features, a container diagram (`docs/`), the setup,
  development, the settings, the API and the folders.

### Removed

- Dependabot: it no longer opens pull requests for new versions of the libraries, the base images and the actions.

### Fixed

- A PDF counted its time frame, dates and times in the time zone of the service, UTC in the Docker image, instead of
  that of the author: a report of last month that was exported just after midnight in Amsterdam on the first of a
  month was about the month before. The page now sends its time zone with the request for a PDF (`timeZone`), and the
  PDF is made in it.

## [0.2.0] - 2026-12-01

The Docker deployment (US-29), the login (US-30), the AI text written by a language model (US-21), and CI/CD.

### Added

- CI on GitHub Actions: every pull request and every change to master builds and tests the service and the web page,
  and builds the Docker image and starts it. A version tag publishes the image to GitHub's container registry with a
  GitHub release.
- A pull request template, Dependabot for the libraries, the base images and the actions, and CONTRIBUTING.md on how
  changes are made, checked and released.
- A format check in CI: the code is formatted as OpenRemote formats its own, with google-java-format for the Java code
  and Prettier and ESLint with OpenRemote's settings for the rest, and an `.editorconfig`.
- US-29: a Docker image of Report Studio and a compose file that runs it in OpenRemote's stack, behind the stack's
  proxy at `/services/report-studio`. The setting `SERVICE_URL` is the address the service registers with the manager,
  and its path is the path the service is served under.
- US-30: a login. The page logs in with OpenRemote's Keycloak, as the manager does, and sends the user's token with
  every call; the service only accepts a valid token that was made for the manager's client. Reading reports needs the
  role `read:services`, saving and deleting them `write:services`, as in Insights, and a user who may only read sees
  the reports without the controls to change them. A saved report is only shown to users who may read all its data.
- AI text: a language model writes the introduction, the findings, a description of each widget and the conclusion of
  a report, from figures that the page computes from the report's data. The model is a setting (`AI_BASE_URL`,
  `AI_MODEL`, `AI_API_KEY`): any API that is compatible with OpenAI's chat completions, hosted or local. Without it
  AI text is switched off. Having text written needs the role `write:services`.

### Changed

- US-29: the page loads the logo of the realm through the service, because a browser cannot always reach the address
  of the manager that the service uses.
- US-30: the service reads the assets and their history, and makes the PDF, with the token of the user instead of its
  service user, so that a user only gets the data that OpenRemote lets them read.
- US-30: only the service itself and the addresses in `FRAME_ANCESTORS`, by default the manager's, may show the page
  in a frame.
- AI text: the text is written by the model instead of from templates, and the dialog of "Generate text" has two
  switches for the figures the model gets ("Add insights beyond the widgets" and "Compare with the previous period"),
  which are kept with the saved report.

## [0.1.0] - 2026-11-26

The first prototype, as it was when the history was rebuilt into pull requests #1 and #2.

### Added

- The report service: a Java 21 service that logs in as a service user, registers in the manager's service registry
  (also as a global service for every realm) and gives the web page the assets, the asset model, the stored history
  and the branding of a realm.
- The web page: a report builder with the widgets of OpenRemote's Insights, in OpenRemote's design system, opened on
  the manager's Services page in the realm that is open there.
- Time frames: the last 7, 30 and 90 days, the last month and the last quarter, counted from the day the report is
  made.
- Saved reports, kept by the service for each realm, with a warning about unsaved changes and a confirmation before a
  report is deleted.
- PDF export: the service prints the report with Playwright's Chromium, so the PDF looks as the report does in Preview.
- The colour and the logo of the realm on the page and in the report.
- The dialogs to instruct the AI and to schedule a report, and the review of generated text. In this version the text
  is written from templates, not by a language model, and schedules do not run yet.
