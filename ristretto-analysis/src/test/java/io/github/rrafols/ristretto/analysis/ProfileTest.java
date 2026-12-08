package io.github.rrafols.ristretto.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProfileTest {

  @Test
  void readsCollapsedStacks(@TempDir Path dir) throws Exception {
    Path file = Files.writeString(dir.resolve("profile.txt"), """
        java/lang/Thread.run;com/example/Main.main_[j];com/example/Sieve.count_[j] 30
        java/lang/Thread.run;com/example/Main.main_[j];com/example/Text.vowels_[i] 10
        com.example.Main.main;com.example.Main.main 5
        not a stack line
        """);
    Profile p = Profile.load(file);
    assertThat(p.totalSamples()).isEqualTo(45);
    assertThat(p.lookup("com/example/Sieve#count(I)I")).isEqualTo(new Profile.Samples(30, 30));
    assertThat(p.lookup("com/example/Main#main([Ljava/lang/String;)V"))
        .as("recursion is counted once per sample")
        .isEqualTo(new Profile.Samples(5, 45));
    assertThat(p.lookup("com/example/Unknown#x()V")).isEqualTo(new Profile.Samples(0, 0));
  }
}
