import com.example.textkit.TextKit;

/** Uses the library through its public API only; run it against the original and the shrunk jar. */
public class LibraryDemo {
  public static void main(String[] args) {
    System.out.println(TextKit.slugify("Héllo, Wörld! Ristretto 1.0"));
    System.out.println(TextKit.wordCount("one two  three, four"));
    System.out.println(TextKit.words("a-b c"));
  }
}
