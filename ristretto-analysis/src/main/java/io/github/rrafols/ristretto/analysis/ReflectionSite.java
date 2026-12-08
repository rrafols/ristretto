package io.github.rrafols.ristretto.analysis;

/**
 * A reflective call found in the program.
 *
 * @param methodId the method containing the call
 * @param api e.g. {@code Class.forName}
 * @param argument the constant argument, or {@code null} if it is computed at runtime
 * @param targetId what it resolved to (class or member id), or {@code null}
 */
public record ReflectionSite(String methodId, String api, String argument, String targetId) {
  public boolean isDynamic() {
    return argument == null;
  }
}
