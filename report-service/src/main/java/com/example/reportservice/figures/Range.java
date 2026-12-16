package com.example.reportservice.figures;

/**
 * A time from {@code from} up to and including {@code to}, in Unix milliseconds.
 *
 * @param from the first moment
 * @param to the last moment
 */
public record Range(long from, long to) {}
