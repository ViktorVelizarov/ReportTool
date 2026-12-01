# Report Studio

[![CI][ci-badge]][ci-runs]

Report Studio turns the data of OpenRemote into reports. It is an external service of the OpenRemote Manager: its users
open it on the Manager's Services page, build a report from the data of their realm, and export it as a PDF.

| Folder or file                     | What it holds                                                                                                                                                                                             |
| ---------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| [report-service](report-service)   | The Java service: it registers with the Manager, reads its data, keeps the saved reports and makes the PDFs. Its README says how to run it.                                                               |
| [frontend](frontend)               | The web page that the service serves: the report builder. Its README describes how it works.                                                                                                              |
| [docker](docker)                   | The Docker image, and a compose file that runs Report Studio in OpenRemote's stack behind its proxy. [Its README](docker/README.md) is the guide to installing a released version in an OpenRemote stack. |
| [CONTRIBUTING.md](CONTRIBUTING.md) | How a change is made, checked and released.                                                                                                                                                               |
| [CHANGELOG.md](CHANGELOG.md)       | What each version changed.                                                                                                                                                                                |

[ci-badge]: https://github.com/ViktorVelizarov/ReportTool/actions/workflows/ci.yml/badge.svg?branch=master
[ci-runs]: https://github.com/ViktorVelizarov/ReportTool/actions/workflows/ci.yml
