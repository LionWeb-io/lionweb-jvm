package io.lionweb.serialization;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.util.Objects;

/**
 * Immutable formatting options for the JSON produced by the serializations: line separator and
 * indentation. The default ({@link #DEFAULT}) is LF and two spaces, matching Gson's pretty
 * printing.
 */
public final class JsonFormatting {
  /** LF line separator and {@link IndentationStyle#TwoSpaces}. */
  public static final JsonFormatting DEFAULT =
      new JsonFormatting(LineSeparator.LF, IndentationStyle.TwoSpaces);

  private final LineSeparator lineSeparator;
  private final IndentationStyle indentationStyle;

  private JsonFormatting(LineSeparator lineSeparator, IndentationStyle indentationStyle) {
    this.lineSeparator = lineSeparator;
    this.indentationStyle = indentationStyle;
  }

  public static JsonFormatting of(LineSeparator lineSeparator, IndentationStyle indentationStyle) {
    Objects.requireNonNull(lineSeparator, "lineSeparator should not be null");
    Objects.requireNonNull(indentationStyle, "indentationStyle should not be null");
    if (lineSeparator == LineSeparator.LF && indentationStyle == IndentationStyle.TwoSpaces) {
      return DEFAULT;
    }
    return new JsonFormatting(lineSeparator, indentationStyle);
  }

  public LineSeparator getLineSeparator() {
    return lineSeparator;
  }

  public IndentationStyle getIndentationStyle() {
    return indentationStyle;
  }

  public JsonFormatting withLineSeparator(LineSeparator lineSeparator) {
    return of(lineSeparator, indentationStyle);
  }

  public JsonFormatting withIndentationStyle(IndentationStyle indentationStyle) {
    return of(lineSeparator, indentationStyle);
  }

  /** Parses the given JSON text and writes it again, pretty-printed with this formatting. */
  public String reformat(String json) {
    JsonElement element = JsonParser.parseString(json);
    return SerializationUtils.createPrettyPrintingGson(lineSeparator, indentationStyle)
        .toJson(element);
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) return true;
    if (!(o instanceof JsonFormatting)) return false;
    JsonFormatting that = (JsonFormatting) o;
    return lineSeparator == that.lineSeparator && indentationStyle == that.indentationStyle;
  }

  @Override
  public int hashCode() {
    return Objects.hash(lineSeparator, indentationStyle);
  }

  @Override
  public String toString() {
    return "JsonFormatting{lineSeparator="
        + lineSeparator
        + ", indentationStyle="
        + indentationStyle
        + "}";
  }
}
