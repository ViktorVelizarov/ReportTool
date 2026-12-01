# How Report Studio is developed

How a change to Report Studio is made, checked and released. It applies to every change, also a small one.

## Branches and pull requests

- `master` always works: it only changes through pull requests whose checks have passed.
- Each user story is a branch of its own from `master`, named after the story (such as `login` for US-30), and comes
  back as one pull request with the story in its title. The pull request template asks for the story and its Trello
  card, what changed, how it was tested, and the READMEs and the changelog.
- A pull request is merged with a merge commit, so that the history shows each story as one unit, and its branch is
  deleted after the merge.
- Commits are small and say in plain words what they do.

## Checks

Every pull request, again on each push to its branch, and every change to `master` run the workflow
`.github/workflows/ci.yml` on GitHub Actions; a branch without a pull request can be checked by hand under Actions,
CI, Run workflow.

| Job          | What it does                                                                                                                                                                                    | The same on your machine                                                                                        |
| ------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------- |
| Service      | Builds the report service with JDK 21, installs Playwright's Chromium and runs all the tests of the service, also those of the PDF export                                                       | `cd report-service`, then `./gradlew installBrowser` once and `./gradlew test`                                  |
| Web page     | Runs the tests of the web page with Node.js 24                                                                                                                                                  | `cd frontend`, then `npm test`                                                                                  |
| Format       | Checks that the code is formatted as OpenRemote formats its own, see [Code style](#code-style)                                                                                                  | `npm ci` once, then `npm run lint`; and `cd report-service`, then `./gradlew spotlessCheck`                     |
| Docker image | Builds the image from `docker/Dockerfile`, starts it without OpenRemote, and checks that it becomes healthy, serves the page and holds no `.env` file; skipped on a commit without a Dockerfile | `docker build -f docker/Dockerfile -t report-studio .`, then `bash .github/scripts/smoke-test.sh report-studio` |

The summary of each run shows the test counts and the size of the image, and the test reports of the service are kept
for 14 days. A pull request into `master` can only be merged when the four jobs pass: in the repository's settings
on GitHub, under Rules (or Branches), a rule for `master` requires a pull request and the status checks "Service",
"Web page", "Format" and "Docker image".

## Code style

The code is formatted as OpenRemote formats its own code, with the same tools and settings, so that it reads the same
as the rest of OpenRemote:

- Java: google-java-format through Spotless (`report-service/build.gradle`), which also removes unused imports.
- The web page, the Markdown and the YAML files: Prettier (`.prettierrc.json`), and ESLint (`.eslintrc.json`) for the
  JavaScript, with OpenRemote's rules except the ones for TypeScript.
- Every file: `.editorconfig` (UTF-8, LF, two spaces, a newline at the end), which most editors follow by themselves.
  `.gitattributes` gives every text file LF line endings, also on Windows.

The Format check fails when a file is not formatted. `./gradlew spotlessApply` in `report-service` and `npm run
format` in the root of the repository format everything; ESLint's other findings, such as an unknown name or a
duplicate key, have to be fixed by hand. The libraries in `frontend/vendor` stay as they are published. The one commit
that formatted the whole code is in `.git-blame-ignore-revs`, so that `git blame` and GitHub skip it.

## Configuration and secrets

- Every setting is an environment variable, read from the environment or from a `.env` file: `report-service/.env`
  for a service that runs on its own, `docker/.env` for the Docker stack. The `.env.example` next to each lists every
  setting with its default.
- Secrets, such as the client ID and secret of the service user and the key of the AI model, are only in those `.env`
  files, which git ignores everywhere in the repository. They are never in a commit or an image: the check of the
  Docker image fails when it holds a `.env` file.
- The pipeline needs no secrets of its own: it uses the token that GitHub gives each run.
- Builds are reproducible: Gradle's wrapper fixes the version of Gradle, `build.gradle` fixes the versions of the
  libraries, the libraries of the web page are vendored with their versions (`frontend/vendor/README.md`), and the
  Docker image starts from fixed base images.

## Dependency updates

Dependabot (`.github/dependabot.yml`) looks every week for new versions of the service's libraries, the Docker base
images and the actions of the pipeline, and opens a pull request for each. It is reviewed and merged like any other
change, once CI passes.

## Releases

Versions follow semantic versioning, `MAJOR.MINOR.PATCH`: 0.x while Report Studio is a prototype, with a new minor
version for each release of new stories and a new patch version for a release of fixes only. The version is set in
`report-service/build.gradle`, and the service tells the manager its version when it registers. `CHANGELOG.md` says
what each version changed.

To release a version:

1. In a pull request, set the version in `report-service/build.gradle` and turn "Unreleased" in `CHANGELOG.md` into
   the section of that version, such as `## [0.2.0] - 2026-12-02`.
2. Merge it, and tag the merge commit on `master` with the version: `git tag v0.2.0`, then `git push origin v0.2.0`.
3. The workflow `.github/workflows/release.yml` runs the checks again, makes sure that the tag is the version in
   `build.gradle` and that the changelog has its section, publishes the image `ghcr.io/<owner>/report-studio` with the
   tags `0.2.0` and `latest`, and makes a GitHub release with the notes of that section.

The pipeline publishes a version but does not deploy it: where Report Studio runs, and who runs it, is agreed with
OpenRemote. A Docker stack runs a version by using its image (`docker compose pull`, then `docker compose up -d`), and
goes back to an earlier version by using that version's tag.
