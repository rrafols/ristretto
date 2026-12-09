package io.github.rrafols.ristretto.maven;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rrafols.ristretto.config.OptimizationLevel;
import org.apache.maven.plugin.MojoFailureException;
import org.junit.jupiter.api.Test;

class OptimizeMojoTest {
  @Test
  void levelsAreCaseInsensitive() throws Exception {
    assertThat(OptimizeMojo.level("size")).isEqualTo(OptimizationLevel.SIZE);
    assertThat(OptimizeMojo.level(" Speed ")).isEqualTo(OptimizationLevel.SPEED);
  }

  @Test
  void unknownLevelFailsTheBuild() {
    assertThatThrownBy(() -> OptimizeMojo.level("fast"))
        .isInstanceOf(MojoFailureException.class)
        .hasMessageContaining("size, balanced or speed");
  }
}
