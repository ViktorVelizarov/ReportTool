/**
 * Takes the place of the report when the page cannot start: says what went wrong and who can help when it keeps
 * happening, and offers to try again.
 */

import { h, replaceChildren } from "../dom.js";
import "../kit/inputs.js";

export function showStartupError(root, message) {
  replaceChildren(
    root,
    h(
      "vaadin-card",
      {
        class: "startup-error",
        theme: "outlined",
        role: "alert",
        "card-title": "Report Studio cannot start",
        "title-heading-level": 1,
      },
      // An error message has no full stop, as it is part of other sentences too; here it is a sentence of its own
      h("p", null, /[.!?]$/.test(message) ? message : `${message}.`),
      h("p", null, "If this keeps happening, ask your administrator to check the Report Studio service."),
      h("or-vaadin-button", { slot: "footer", theme: "primary", onclick: () => location.reload() }, "Try again")
    )
  );
}
