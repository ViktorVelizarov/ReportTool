package com.example.reportservice.branding;

import com.example.reportservice.auth.Access;
import com.example.reportservice.openremote.Ids;
import com.example.reportservice.openremote.ManagerClient;
import com.example.reportservice.openremote.ManagerClient.ManagerFile;
import com.example.reportservice.web.ApiException;
import com.example.reportservice.web.Binary;
import com.example.reportservice.web.Request;
import com.example.reportservice.web.Router;
import java.io.IOException;

/**
 * The branding endpoints: {@code GET /branding}, for users with the role {@code read:services}, and
 * {@code GET /branding/logo}, for anyone, because a browser loads an image without the token of the user and the
 * manager gives the logo to anyone as well. They read the realm of the {@code realm} query parameter; without it the
 * branding is that of the realm of the user, and the logo that of the realm of the service user.
 */
public final class BrandingEndpoints {

    private final ManagerClient manager;
    private final BrandingClient branding;

    public BrandingEndpoints(ManagerClient manager) {
        this.manager = manager;
        this.branding = new BrandingClient(manager);
    }

    public void register(Router router) {
        router.get("/branding", Access.READ, this::getBranding);
        router.get("/" + Branding.LOGO_ADDRESS, Access.PUBLIC, this::getLogo);
    }

    /** {@code GET /branding?realm=}: the primary colour and the logo of the realm, each only if the realm has one. */
    private Object getBranding(Request request) throws IOException, InterruptedException {
        return branding.branding(request.realm());
    }

    /** {@code GET /branding/logo?realm=}: the image of the logo of the realm, when it is a file of the manager. */
    private Object getLogo(Request request) throws IOException, InterruptedException {
        ManagerFile logo = branding.logo(request.query("realm", Ids.REALM, "realm", manager.realm()));
        if (logo == null) {
            throw new ApiException(404, "the realm has no logo on the manager");
        }
        return new Binary(logo.contentType(), logo.content());
    }
}
