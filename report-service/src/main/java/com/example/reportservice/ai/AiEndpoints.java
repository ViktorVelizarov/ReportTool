package com.example.reportservice.ai;

import com.example.reportservice.auth.Access;
import com.example.reportservice.auth.User;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.web.Request;
import com.example.reportservice.web.Router;
import java.io.IOException;
import java.util.function.Function;

/**
 * The AI text endpoints: {@code GET /ai/status} and {@code POST /ai/text}. The paths have two
 * parts, so that a realm that is called {@code ai} can still be opened as {@code /ai}. Both are for
 * a user with the role {@code write:services}, as OpenRemote asked: having the text written is part
 * of making a report. Without a login, or without the role, nothing is sent to the model.
 */
public final class AiEndpoints {

  private final TextWriter writer;
  private final Function<User, ManagerApi> managerAs;

  /**
   * @param writer what has the text written
   * @param managerAs the manager's API as the user, which gives what data the user may read
   */
  public AiEndpoints(TextWriter writer, Function<User, ManagerApi> managerAs) {
    this.writer = writer;
    this.managerAs = managerAs;
  }

  public void register(Router router) {
    router.get("/ai/status", Access.WRITE, request -> writer.status());
    router.post("/ai/text", Access.WRITE, this::writeText);
  }

  /**
   * {@code POST /ai/text?realm=}: the text that the model writes for the report in the body ({@link
   * TextRequest#of}), from the figures of the data that the user may read: {@code {introduction,
   * findings, descriptions: {widget id: text}, conclusion}} ({@link ReportText}). The service reads
   * the figures, makes the prompt, adds the key, makes the call and checks the shape of the answer.
   */
  private Object writeText(Request request) throws IOException, InterruptedException {
    // without a model no body is of use, so that is said first, whatever the body is
    writer.requireSetUp();
    String realm = request.realm();
    TextRequest report = TextRequest.of(request.jsonBody());
    return writer.write(managerAs.apply(request.user()), realm, report);
  }
}
