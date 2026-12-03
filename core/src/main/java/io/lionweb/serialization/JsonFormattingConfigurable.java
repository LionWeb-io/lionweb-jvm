package io.lionweb.serialization;

import java.util.Objects;

/**
 * Formatting options of the JSON produced by a serialization. Implementors only need to store a
 * {@link JsonFormatting}, all the other accessors are derived from it.
 */
public interface JsonFormattingConfigurable {

  /** The line separator and indentation used in serialized JSON strings. */
  JsonFormatting getFormatting();

  /** Sets line separator and indentation used in serialized JSON strings at once. */
  void setFormatting(JsonFormatting formatting);

  /** The line separator used in serialized JSON strings. {@link LineSeparator#LF} by default. */
  default LineSeparator getLineSeparator() {
    return getFormatting().getLineSeparator();
  }

  /** Sets the line separator used in serialized JSON strings. */
  default void setLineSeparator(LineSeparator lineSeparator) {
    setFormatting(
        getFormatting()
            .withLineSeparator(
                Objects.requireNonNull(lineSeparator, "lineSeparator should not be null")));
  }

  /** The indentation used in serialized JSON strings. */
  default IndentationStyle getIndentationStyle() {
    return getFormatting().getIndentationStyle();
  }

  /**
   * Sets the indentation used in serialized JSON strings. {@link IndentationStyle#TwoSpaces} (the
   * default) matches Gson's default pretty printing.
   */
  default void setIndentationStyle(IndentationStyle indentationStyle) {
    setFormatting(
        getFormatting()
            .withIndentationStyle(
                Objects.requireNonNull(indentationStyle, "indentationStyle should not be null")));
  }
}
