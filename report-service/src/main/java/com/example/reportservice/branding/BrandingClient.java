package com.example.reportservice.branding;

import com.example.reportservice.openremote.ManagerClient;
import com.example.reportservice.openremote.ManagerClient.ManagerFile;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;

/**
 * Reads the branding of a realm from the manager's configuration ({@code /api/{realm}/configuration/manager}). The
 * configuration is public and the same for every realm, so it is read from the realm of the service user, which the
 * service can always call.
 */
final class BrandingClient {

    private final ManagerClient manager;

    BrandingClient(ManagerClient manager) {
        this.manager = manager;
    }

    /** The branding of the realm; without colour or logo if the manager has no configuration or the realm sets none. */
    Branding branding(String realm) throws IOException, InterruptedException {
        return Branding.of(configuration(), realm);
    }

    /**
     * The image of the logo of the realm when the logo is a file of the manager; null if the realm has none there.
     *
     * @throws IOException also if the manager answers with something that is not an image
     */
    ManagerFile logo(String realm) throws IOException, InterruptedException {
        String path = Branding.logoOnManager(configuration(), realm);
        if (path == null) {
            return null;
        }
        ManagerFile file = manager.file(path);
        if (!file.contentType().startsWith("image/")) {
            throw new IOException("the logo of realm " + realm + " is not an image but " + file.contentType());
        }
        return file;
    }

    private JsonNode configuration() throws IOException, InterruptedException {
        return manager.request("GET", "/configuration/manager", null);
    }
}
