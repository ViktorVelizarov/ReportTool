package com.example.reportservice.branding;

import com.example.reportservice.openremote.Ids;
import com.example.reportservice.openremote.ManagerClient;
import com.example.reportservice.openremote.ManagerClient.ManagerFile;
import com.example.reportservice.web.ApiException;
import com.example.reportservice.web.Binary;
import com.example.reportservice.web.Request;
import com.example.reportservice.web.Router;
import java.io.IOException;

/**
 * The branding endpoints: {@code GET /branding} and {@code GET /branding/logo}. They read the realm of the
 * {@code realm} query parameter, or the realm of the service user if there is none.
 */
public final class BrandingEndpoints {

    private final ManagerClient manager;
    private final BrandingClient branding;

    public BrandingEndpoints(ManagerClient manager) {
        this.manager = manager;
        this.branding = new BrandingClient(manager);
    }

    public void register(Router router) {
        router.get("/branding", this::getBranding);
        router.get("/" + Branding.LOGO_ADDRESS, this::getLogo);
    }

    /** {@code GET /branding?realm=}: the primary colour and the logo of the realm, each only if the realm has one. */
    private Object getBranding(Request request) throws IOException, InterruptedException {
        return branding.branding(realm(request));
    }

    /** {@code GET /branding/logo?realm=}: the image of the logo of the realm, when it is a file of the manager. */
    private Object getLogo(Request request) throws IOException, InterruptedException {
        ManagerFile logo = branding.logo(realm(request));
        if (logo == null) {
            throw new ApiException(404, "the realm has no logo on the manager");
        }
        return new Binary(logo.contentType(), logo.content());
    }

    private String realm(Request request) {
        return request.query("realm", Ids.REALM, "realm", manager.realm());
    }
}
