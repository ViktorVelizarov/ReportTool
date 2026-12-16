package com.example.reportservice.ai;

import com.example.reportservice.config.AiSettings;
import com.example.reportservice.figures.FigureReader;
import com.example.reportservice.figures.ReportFigures;
import com.example.reportservice.model.ModelClient;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.web.ApiException;
import java.io.IOException;
import java.time.InstantSource;

/**
 * Has the AI write the text of a report: the service reads the figures of the report ({@link
 * FigureReader}), makes the prompt from them and the instructions of the author ({@link Prompt}),
 * has the model write the text ({@link ChatClient}) and checks its shape. Both the web interface
 * ({@link AiEndpoints}) and the schedules of the report templates have their text written here, so
 * the limits on the calls to the model are for both.
 */
public final class TextWriter {

  /**
   * The longest prompt, in characters (some 15,000 tokens): the figures of a large report are far
   * below it.
   */
  static final int MAX_PROMPT_CHARS = 60_000;

  static final int MAX_CALLS_AT_A_TIME = 2;
  static final int MAX_CALLS_PER_MINUTE = 10;

  private final AiStatus status;
  private final ChatClient model;
  private final CallLimits limits;
  private final ModelClient assetModel;

  /**
   * @param settings the settings of the model that writes the text, or null when AI text is not set
   *     up
   * @param clock the time, for the limit on the calls in a minute
   * @param serviceUser the manager's API as the service user, which reads the asset model, the same
   *     for everyone, for the units of the attributes
   */
  public TextWriter(AiSettings settings, InstantSource clock, ManagerApi serviceUser) {
    this.status = AiStatus.of(settings);
    this.model = settings == null ? null : new ChatClient(settings);
    this.limits = new CallLimits(MAX_CALLS_AT_A_TIME, MAX_CALLS_PER_MINUTE, clock);
    this.assetModel = new ModelClient(serviceUser);
  }

  /** Whether AI text is set up, and by which model. */
  AiStatus status() {
    return status;
  }

  /**
   * The text that the AI writes for a report, from its figures as the reader may read them.
   *
   * @param reader the manager's API as whoever has the text written, which gives what they may read
   * @param realm the realm whose data the report shows
   * @param report the report, with the instructions of its author
   * @throws ApiException 503 if AI text is not set up; 400 if a question for the AI is not
   *     answered, or the report has a time frame, a widget or a time of a widget that the web
   *     interface does not have; 429 if the model has as many calls as it may have; 413 if the
   *     report has too many figures, or an attribute too many data points for one query; 502 or 504
   *     if the model gives no text that can be used, or not in time
   * @throws IOException if the manager cannot be read
   */
  public ReportText write(ManagerApi reader, String realm, TextRequest report)
      throws IOException, InterruptedException {
    requireSetUp();
    if (!report.instructions().complete()) {
      throw new ApiException(400, "the questions for the AI are not answered");
    }
    if (!limits.tryEnter()) {
      throw new ApiException(429, "the AI is busy: try again in a moment");
    }
    try {
      Prompt prompt = Prompt.of(figuresOf(reader, realm, report), report.instructions());
      if (prompt.length() > MAX_PROMPT_CHARS) {
        throw new ApiException(413, "the report has too many figures for the AI");
      }
      TextAnswer answer = model.write(prompt.system(), prompt.user(), prompt.widgetIds().size());
      return ReportText.of(answer, prompt.widgetIds());
    } finally {
      limits.leave();
    }
  }

  /**
   * @throws ApiException 503 if AI text is not set up
   */
  void requireSetUp() {
    if (model == null) {
      throw new ApiException(503, "AI text is not set up");
    }
  }

  private ReportFigures figuresOf(ManagerApi reader, String realm, TextRequest report)
      throws IOException, InterruptedException {
    try {
      return FigureReader.read(
          reader,
          assetModel.assetInfos(),
          realm,
          report.name(),
          report.periodId(),
          report.asOf(),
          report.zone(),
          report.template());
    } catch (IllegalArgumentException e) {
      throw new ApiException(400, "invalid report: " + e.getMessage());
    }
  }
}
