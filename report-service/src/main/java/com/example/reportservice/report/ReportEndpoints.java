package com.example.reportservice.report;

import com.example.reportservice.auth.Access;
import com.example.reportservice.auth.User;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.report.ReportData.AttributeRef;
import com.example.reportservice.web.ApiException;
import com.example.reportservice.web.NoContent;
import com.example.reportservice.web.Request;
import com.example.reportservice.web.Router;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The endpoints of the saved reports: {@code GET /reports} and {@code GET /reports/{id}} for users with the role
 * {@code read:services}, and {@code POST /reports}, {@code PUT /reports/{id}} and {@code DELETE /reports/{id}} for
 * users with the role {@code write:services}. They work on the reports of the realm of the {@code realm} query
 * parameter, or of the realm of the user if there is none, and keep them in a {@link ReportStore}.
 *
 * <p>The saved reports of a realm are shared by everyone who may use the realm, but a report is only there for a user
 * who may read all the data that it shows ({@link ReportData}): the others do not see it in the list, and cannot open,
 * save over or delete it (404). A user may save a report only when they may read all its data (403 otherwise). A super
 * user may read every asset there is, so every report is there for them, also one with an asset that was deleted,
 * which they can then mend or delete.
 */
public final class ReportEndpoints {

    private final ReportStore store;
    private final Function<User, ManagerApi> managerAs;

    /**
     * @param folder    where the reports are kept; it is made if it is not there
     * @param clock     the time that a report is saved at
     * @param managerAs the manager's API as the user, which gives what data the user may read
     * @throws IOException if the folder cannot be made
     */
    public ReportEndpoints(Path folder, Clock clock, Function<User, ManagerApi> managerAs) throws IOException {
        this.store = new ReportStore(folder, clock);
        this.managerAs = managerAs;
    }

    public void register(Router router) {
        router.get("/reports", Access.READ, this::list);
        router.post("/reports", Access.WRITE, this::create);
        router.get("/reports/{id}", Access.READ, this::open);
        router.put("/reports/{id}", Access.WRITE, this::replace);
        router.delete("/reports/{id}", Access.WRITE, this::remove);
    }

    /**
     * {@code GET /reports?realm=}: the saved reports of the realm that are there for the user, by name, each as
     * {@code {id, name, updatedAt}}.
     */
    private Object list(Request request) throws IOException, InterruptedException {
        List<SavedReport> reports = store.list(request.realm());
        return reports.stream().filter(shownTo(request, reports)).map(SavedReport::summary).toList();
    }

    /**
     * {@code POST /reports?realm=}: saves the report in the body as a new report. The body has the {@code name},
     * {@code periodId} and {@code template} of the report, and its {@code instructions} and {@code schedule} if it has
     * any. The answer is the {@code {id, name, updatedAt}} of the report; a name that another report of the realm has
     * is a 409.
     */
    private Object create(Request request) throws IOException, InterruptedException {
        ReportDraft draft = ReportDraft.of(request.jsonBody());
        requireReadable(request, draft.template());
        return store.create(request.realm(), draft);
    }

    /** {@code GET /reports/{id}?realm=}: the saved report with everything that was saved of it. */
    private Object open(Request request) throws IOException, InterruptedException {
        return shownReport(request);
    }

    /**
     * {@code PUT /reports/{id}?realm=}: saves the report in the body over the saved report with the ID, under the name
     * the body gives it. Answers like {@code POST /reports}; an ID that the realm does not have is a 404.
     */
    private Object replace(Request request) throws IOException, InterruptedException {
        SavedReport saved = shownReport(request);
        ReportDraft draft = ReportDraft.of(request.jsonBody());
        requireReadable(request, draft.template());
        return store.update(request.realm(), saved.id(), draft);
    }

    /**
     * {@code DELETE /reports/{id}?realm=}: removes the saved report with the ID, whose name is then free again. The
     * answer has no body; an ID that the realm does not have is a 404.
     */
    private Object remove(Request request) throws IOException, InterruptedException {
        store.delete(request.realm(), shownReport(request).id());
        return new NoContent();
    }

    /**
     * The saved report with the ID of the path, when it is there for the user.
     *
     * @throws ApiException 404 if the realm has no such report, or it is not there for the user
     */
    private SavedReport shownReport(Request request) throws IOException, InterruptedException {
        SavedReport report = store.find(request.realm(), request.path("id", ReportStore.ID, "report id")).orElse(null);
        if (report == null || !shownTo(request, List.of(report)).test(report)) {
            throw new ApiException(404, "report not found");
        }
        return report;
    }

    /** Which of the reports are there for the user who asks: all of them for a super user, else those they may read. */
    private Predicate<SavedReport> shownTo(Request request, List<SavedReport> reports)
            throws IOException, InterruptedException {
        User user = request.user();
        if (user.superUser()) {
            return report -> true;
        }
        Set<AttributeRef> shown = new HashSet<>();
        reports.forEach(report -> shown.addAll(ReportData.shownBy(report.template())));
        Set<AttributeRef> readable = ReportData.readable(managerAs.apply(user), request.realm(), shown);
        return report -> readable.containsAll(ReportData.shownBy(report.template()));
    }

    /** @throws ApiException 403 if the template shows data that the user who asks may not read */
    private void requireReadable(Request request, JsonNode template) throws IOException, InterruptedException {
        User user = request.user();
        Set<AttributeRef> shown = ReportData.shownBy(template);
        if (!user.superUser() && !shown.isEmpty()
                && !ReportData.readable(managerAs.apply(user), request.realm(), shown).containsAll(shown)) {
            throw new ApiException(403, "the report shows data that you may not read");
        }
    }
}
