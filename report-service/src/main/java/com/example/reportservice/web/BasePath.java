package com.example.reportservice.web;

import com.sun.net.httpserver.Filter;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.Request;
import java.io.IOException;
import java.net.URI;

/**
 * Lets the service be served under a path of its own, such as {@code /services/report-studio}, which OpenRemote's proxy
 * sends to it unchanged. A request under that path is handled as if the path were not there, so the routes and the web
 * interface stay the same; a request without it, such as one of the browser that makes the PDFs, is handled as it is.
 * The path itself is redirected to the path with a slash, from which the relative addresses of the web interface work.
 */
public final class BasePath {

    private BasePath() { }

    /** Serves what the context serves under {@code basePath} as well; with {@code ""} nothing changes. */
    public static void serveUnder(HttpContext context, String basePath) {
        if (basePath.isEmpty()) {
            return;
        }
        context.getFilters().add(redirectToSlash(basePath));
        context.getFilters().add(Filter.adaptRequest("removes " + basePath, request -> without(basePath, request)));
    }

    private static Filter redirectToSlash(String basePath) {
        return new Filter() {
            @Override
            public void doFilter(HttpExchange exchange, Chain chain) throws IOException {
                URI uri = exchange.getRequestURI();
                if (!basePath.equals(uri.getRawPath())) {
                    chain.doFilter(exchange);
                    return;
                }
                try (exchange) {
                    exchange.getResponseHeaders().set("Location", withQuery(basePath + "/", uri));
                    exchange.sendResponseHeaders(302, -1);
                }
            }

            @Override
            public String description() {
                return "redirects " + basePath + " to " + basePath + "/";
            }
        };
    }

    /** The request with the base path taken off the front of its path, or the request itself if it does not have it. */
    private static Request without(String basePath, Request request) {
        URI uri = request.getRequestURI();
        String path = uri.getRawPath();
        if (path == null || !path.startsWith(basePath + "/")) {
            return request;
        }
        URI inner = URI.create(withQuery(path.substring(basePath.length()), uri));
        return new Request() {
            @Override
            public URI getRequestURI() {
                return inner;
            }

            @Override
            public String getRequestMethod() {
                return request.getRequestMethod();
            }

            @Override
            public Headers getRequestHeaders() {
                return request.getRequestHeaders();
            }
        };
    }

    private static String withQuery(String path, URI uri) {
        return uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery();
    }
}
