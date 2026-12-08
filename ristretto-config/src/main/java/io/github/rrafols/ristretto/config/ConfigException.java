package io.github.rrafols.ristretto.config;

/** Invalid configuration. */
public final class ConfigException extends RuntimeException {
  public ConfigException(String message) {
    super(message);
  }
}
