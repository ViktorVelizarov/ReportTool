package com.example.reportservice.web;

/**
 * An answer without a body, for a {@link Router.Handler} to return: the response is {@code 204 No
 * Content}, as for a report template that was removed.
 */
public record NoContent() {}
