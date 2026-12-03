package io.lionweb.serialization;

/** Line separator used when pretty-printing serialized JSON. */
public enum LineSeparator {
  /** "\n", on every OS. */
  LF("\n"),
  /** "\r\n", on every OS. */
  CRLF("\r\n"),
  /** The line separator of the local OS, from {@link System#lineSeparator()}. */
  SYSTEM(null);

  private final String separator;

  LineSeparator(String separator) {
    this.separator = separator;
  }

  /** The string used to separate lines. For {@link #SYSTEM} it is resolved at each call. */
  public String getSeparator() {
    return separator != null ? separator : System.lineSeparator();
  }
}
