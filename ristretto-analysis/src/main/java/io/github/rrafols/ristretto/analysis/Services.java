package io.github.rrafols.ristretto.analysis;

import io.github.rrafols.ristretto.journal.JavaNames;
import io.github.rrafols.ristretto.model.ClassPool;
import io.github.rrafols.ristretto.model.Resource;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** {@code META-INF/services} files: service interface to provider classes (internal names). */
public final class Services {
  public static final String PREFIX = "META-INF/services/";

  private Services() {}

  public static Map<String, List<String>> parse(ClassPool pool) {
    Map<String, List<String>> result = new TreeMap<>();
    for (Resource r : pool.resources()) {
      if (!r.path().startsWith(PREFIX) || r.path().length() == PREFIX.length()) {
        continue;
      }
      String iface = JavaNames.internalName(r.path().substring(PREFIX.length()));
      List<String> providers = result.computeIfAbsent(iface, k -> new ArrayList<>());
      for (String line : new String(r.data(), StandardCharsets.UTF_8).split("\n")) {
        String provider = providerName(line);
        if (provider != null && !providers.contains(provider)) {
          providers.add(provider);
        }
      }
    }
    return result;
  }

  /** Internal name of the provider on a services file line, or {@code null}. */
  public static String providerName(String line) {
    int hash = line.indexOf('#');
    String clean = (hash >= 0 ? line.substring(0, hash) : line).trim();
    return clean.isEmpty() ? null : JavaNames.internalName(clean);
  }
}
