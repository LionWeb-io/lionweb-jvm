package io.lionweb.serialization;

/** Indentation used when pretty-printing serialized JSON. */
public enum IndentationStyle {
  /** Two spaces per level, matching Gson's default pretty printing. */
  TwoSpaces("  "),
  /** Four spaces per level. */
  FourSpaces("    ");

  private final String indent;

  IndentationStyle(String indent) {
    this.indent = indent;
  }

  /** The string used to indent one level. */
  public String getIndent() {
    return indent;
  }
}
