package com.example.reportservice.openremote;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;

/**
 * The manager's REST API, called as someone: the service user ({@link ManagerClient}), or a user that the service reads
 * for ({@link ManagerClient#as}).
 */
@FunctionalInterface
public interface ManagerApi {

    /**
     * Calls {@code /api/{realm}{path}}, in the realm of whoever calls; a non-null body is sent as JSON. Returns the
     * parsed JSON response, or null if it was empty.
     *
     * @throws HttpStatusException on a non-2xx response
     */
    JsonNode request(String method, String path, JsonNode body) throws IOException, InterruptedException;
}
