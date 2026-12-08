package io.github.rrafols.ristretto.model;

/** A non-class entry of the program (properties, services files, images...). */
public record Resource(String path, byte[] data, String origin) {}
